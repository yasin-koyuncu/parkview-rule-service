package com.parkview.ruleengine.service.fine;

import com.parkview.platform.security.Plates;
import com.parkview.platform.web.ResourceNotFoundException;
import com.parkview.platform.web.TooManyRequestsException;
import com.parkview.ruleengine.config.PublicLookupProperties;
import com.parkview.ruleengine.domain.Fine;
import com.parkview.ruleengine.domain.PublicFineLookup;
import com.parkview.ruleengine.dto.response.PublicFineResponse;
import com.parkview.ruleengine.mapper.EvidenceMapper;
import com.parkview.ruleengine.repository.FineRepository;
import com.parkview.ruleengine.repository.PublicFineLookupRepository;
import com.parkview.ruleengine.util.PlateCountries;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * The public fine page (ADR 0020): a fine is read with its number and the plate, without signing in.
 *
 * <p>An unknown fine number and a wrong plate are the same answer ({@link ResourceNotFoundException}, code {@code notFound.fine}), so the page
 * cannot tell which numbers exist or which plate belongs to a fine. Wrong plates are counted per fine number within the window, for numbers that
 * do not exist as well; the next try after the limit is a 429 whatever the number. Every look-up is recorded, and the rows must survive the
 * exception that answers the request: this class is not transactional, the decision is made in a transaction of its own (see {@link #decide}) that
 * commits before the answer is thrown. The plate that was typed is never stored or logged.
 *
 * <p>The count of wrong plates is check-then-act (count, read the fine, save a row), so the decision runs under a Postgres advisory lock on the
 * fine number: calls for one number that arrive together are decided one after the other, and the sixth wrong plate in a window is refused
 * instead of every call in flight seeing fewer than five (review F14). Calls for other numbers do not wait for each other.
 */
@Service
@RequiredArgsConstructor
public class PublicFineService {

    /** The key of the advisory lock is this text and the fine number, so no other use of advisory locks in the database can share it. */
    private static final String LOCK_PREFIX = "rule.public-fine-lookup:";

    private final FineRepository fines;
    private final FineEvidenceService evidence;
    private final PublicFineLookupRepository lookups;
    private final PublicLookupProperties properties;
    private final TransactionTemplate transaction;
    private final Clock clock;

    /** What one look-up came to; the answer is made from it after the transaction has committed. */
    private sealed interface Decision {
        record Locked(Duration retryAfter) implements Decision {
        }

        record NotFound() implements Decision {
        }

        record Found(Fine fine) implements Decision {
        }
    }

    /**
     * @param country       the registration country of the plate, any case; absent means {@code SE} (ADR 0025 D9)
     * @param typedPlate    the plate as typed; compared after normalisation
     * @param clientAddress the address of the caller, only stored as a keyed hash; may be null
     * @throws ResourceNotFoundException the number is unknown or the plate is not the one of the fine
     * @throws TooManyRequestsException  the fine number took too many wrong plates in the window
     */
    public PublicFineResponse lookup(UUID fineId, String country, String typedPlate, String clientAddress) {
        Instant now = clock.instant();
        String clientHash = hash(clientAddress);
        String typedCountry = PlateCountries.of(country);

        Decision decision = transaction.execute(status -> decide(fineId, typedCountry, typedPlate, now, clientHash));
        return switch (decision) {
            case Decision.Locked locked ->
                    throw TooManyRequestsException.coded("publicLookup.locked", "Too many attempts for this fine. Try again later.", locked.retryAfter());
            case Decision.NotFound notFound -> throw new ResourceNotFoundException("Fine", fineId);
            case Decision.Found found -> EvidenceMapper.toPublic(evidence.explain(found.fine()));
        };
    }

    /**
     * Counts the wrong plates, reads the fine and records the outcome, as one step per fine number: the advisory lock is held until the
     * transaction commits, so a second call for the same number counts after the row of the first is there.
     */
    private Decision decide(UUID fineId, String typedCountry, String typedPlate, Instant now, String clientHash) {
        lookups.lockXact(LOCK_PREFIX + fineId);

        List<Instant> failures = lookups.failuresSince(fineId, now.minus(properties.window()));
        if (failures.size() >= properties.maxFailures()) {
            lookups.save(PublicFineLookup.of(fineId, now, PublicFineLookup.LOCKED, clientHash));
            return new Decision.Locked(Duration.between(now, failures.get(failures.size() - properties.maxFailures()).plus(properties.window())));
        }

        Optional<Fine> fine = fines.findById(fineId).filter(f -> samePlate(f.getCountry(), f.getPlate(), typedCountry, typedPlate));
        if (fine.isEmpty()) {
            lookups.save(PublicFineLookup.of(fineId, now, PublicFineLookup.NOT_FOUND, clientHash));
            return new Decision.NotFound();
        }
        lookups.save(PublicFineLookup.of(fineId, now, PublicFineLookup.OK, clientHash));
        return new Decision.Found(fine.get());
    }

    /**
     * Equal after normalisation, country and text, compared in constant time (the plate is the second factor): the same text registered
     * in another country is another plate.
     */
    private static boolean samePlate(String storedCountry, String stored, String typedCountry, String typed) {
        String a = Plates.normalizeOrNull(stored);
        String b = Plates.normalizeOrNull(typed);
        boolean sameCountry = MessageDigest.isEqual(storedCountry.getBytes(StandardCharsets.UTF_8), typedCountry.getBytes(StandardCharsets.UTF_8));
        return a != null && b != null && sameCountry
                && MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    /** HMAC-SHA-256 of the address with {@code hash-salt} as key (plain SHA-256 while no salt is set), first 16 bytes in hex; null for no address. */
    private String hash(String address) {
        if (address == null || address.isBlank()) {
            return null;
        }
        try {
            byte[] bytes;
            String salt = properties.hashSalt();
            if (salt == null || salt.isEmpty()) {
                bytes = MessageDigest.getInstance("SHA-256").digest(address.getBytes(StandardCharsets.UTF_8));
            } else {
                Mac mac = Mac.getInstance("HmacSHA256");
                mac.init(new SecretKeySpec(salt.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
                bytes = mac.doFinal(address.getBytes(StandardCharsets.UTF_8));
            }
            return HexFormat.of().formatHex(bytes, 0, 16);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA-256 is not available", e);
        }
    }
}
