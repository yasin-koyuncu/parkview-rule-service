package com.parkview.ruleengine.mapper;

import com.parkview.ruleengine.domain.type.DisputeStatus;
import com.parkview.ruleengine.domain.Fine;
import com.parkview.ruleengine.dto.response.FineResponse;
import com.parkview.ruleengine.dto.response.InternalFineResponse;
import com.parkview.ruleengine.dto.response.SiteFineSummaryResponse;
import com.parkview.ruleengine.repository.FineRepository;
import com.parkview.ruleengine.service.fine.FineAddress;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

public final class FineMapper {

    private FineMapper() {
    }

    /**
     * One entry per site from the rows per site and currency, in their order.
     *
     * @param withOld whether the count of old fines was asked for
     */
    public static List<SiteFineSummaryResponse> toSiteSummaries(List<FineRepository.UnpaidAtSite> rows, boolean withOld) {
        Map<String, List<FineRepository.UnpaidAtSite>> bySite = rows.stream()
                .collect(Collectors.groupingBy(FineRepository.UnpaidAtSite::getSiteId, LinkedHashMap::new, Collectors.toList()));
        return bySite.entrySet().stream().map(site -> new SiteFineSummaryResponse(
                site.getKey(),
                site.getValue().stream().mapToLong(FineRepository.UnpaidAtSite::getUnpaid).sum(),
                site.getValue().stream().map(FineRepository.UnpaidAtSite::getOldestIssuedAt).min(Comparator.naturalOrder()).orElse(null),
                site.getValue().stream().map(row -> new SiteFineSummaryResponse.Amount(row.getCurrency(), row.getAmount())).toList(),
                withOld ? site.getValue().stream().mapToLong(FineRepository.UnpaidAtSite::getOldCount).sum() : null)).toList();
    }

    /** @param disputed whether a dispute is open: payment-service must not start a payment for the fine */
    /** @param address the address of the zone, else of the site, null when unknown (see {@code FineAddress}) */
    public static InternalFineResponse toInternalResponse(Fine f, boolean disputed, FineAddress.Place place) {
        return new InternalFineResponse(f.getId(), f.getPlate(), f.getCountry(), f.getUserId(), f.getZoneId(), f.getSiteId(),
                f.getAmount(), f.getCurrency(), f.isPaid(), f.isVoided(), disputed, f.getIssuedAt(), place.address(), place.siteName());
    }

    /**
     * Public view: deliberately without the owner's user id. {@code reason} is the stored lower-case form.
     *
     * @param disputeStatus status of the latest dispute of the fine, null when it never had one; {@code disputed} is true while it is open
     * @param withImagePath false for a caller without {@code violation:read} (a driver): the storage key of the camera snapshot is evidence
     *                      for staff, drivers get it through the evidence endpoint only (ADR 0008)
     */
    public static FineResponse toResponse(Fine f, DisputeStatus disputeStatus, boolean withImagePath) {
        return new FineResponse(f.getId(), f.getPlate(), f.getCountry(), f.getZoneId(), f.getSiteId(),
                f.getReason().name().toLowerCase(Locale.ROOT),
                f.getAmount(), f.getCurrency(), f.getIssuedAt(), f.isPaid(), withImagePath ? f.getImagePath() : null, f.getPaidAt(), f.isVoided(), f.getVoidedAt(),
                disputeStatus == DisputeStatus.OPEN, disputeStatus == null ? null : disputeStatus.wire());
    }
}
