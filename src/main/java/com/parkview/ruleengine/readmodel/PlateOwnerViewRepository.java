package com.parkview.ruleengine.readmodel;

import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Read-only access to {@link PlateOwnerView}; deliberately not a CrudRepository, so there is no save or delete. */
@Transactional(readOnly = true)
public interface PlateOwnerViewRepository extends Repository<PlateOwnerView, UUID> {

    /** The registration of the plate in the country; (country, plate) is unique in the view, the first is the only one. */
    Optional<PlateOwnerView> findFirstByCountryAndPlate(String country, String plate);

    List<PlateOwnerView> findByUserId(UUID userId);
}
