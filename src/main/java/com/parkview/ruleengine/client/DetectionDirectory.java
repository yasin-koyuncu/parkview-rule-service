package com.parkview.ruleengine.client;

import com.parkview.platform.security.Plates;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Port: camera detections owned by ingestion-service. Today a read of {@code detections}. */
public interface DetectionDirectory {

    /**
     * The detections of the plate of the country at the site between {@code from} and {@code to} that count as evidence (rejected
     * ones do not), newest first, at most {@code limit}. A plate is its country and its text (ADR 0025 D9): the same text from
     * another country is never evidence.
     */
    List<Detection> involvedIn(String country, String normalizedPlate, String siteId, Instant from, Instant to, int limit);

    /** Same for a Swedish plate: the plate-only form from before a plate carried its country. */
    default List<Detection> involvedIn(String normalizedPlate, String siteId, Instant from, Instant to, int limit) {
        return involvedIn(Plates.DEFAULT_COUNTRY, normalizedPlate, siteId, from, to, limit);
    }

    /**
     * @param imagePath storage key of the camera snapshot, null when none was stored
     * @param confidence detector confidence 0..1, null when the plate was typed in or the detector gave none
     */
    record Detection(UUID id, String imagePath, BigDecimal confidence, Instant at) {
    }
}
