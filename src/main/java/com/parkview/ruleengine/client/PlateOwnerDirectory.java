package com.parkview.ruleengine.client;

import java.util.Optional;
import java.util.UUID;

/** Port: who owns a plate (user registered it in the app). Today a read of {@code identity.v_user_plates}. */
public interface PlateOwnerDirectory {

    /**
     * The user who registered the plate in that country (ADR 0025 D9): the same text registered in another country is another plate
     * and gives nobody.
     *
     * @param country         the registration country of the plate, upper-case ISO 3166-1 alpha-2
     * @param normalizedPlate the plate as {@code Plates.normalize} gives it
     */
    Optional<UUID> ownerOf(String country, String normalizedPlate);
}
