package com.parkview.ruleengine.client.jpa;

import com.parkview.platform.domain.Place;
import com.parkview.ruleengine.client.TariffDirectory;
import com.parkview.ruleengine.readmodel.SiteView;
import com.parkview.ruleengine.readmodel.SiteViewRepository;
import com.parkview.ruleengine.readmodel.ZoneView;
import com.parkview.ruleengine.readmodel.ZoneViewRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Optional;

@Component
@RequiredArgsConstructor
class JpaTariffDirectory implements TariffDirectory {

    private final ZoneViewRepository zones;
    private final SiteViewRepository sites;

    @Override
    public Optional<Integer> pricePerHourOf(Place place) {
        if (place.hasZone()) {
            return zones.findById(place.zoneId()).map(ZoneView::getPricePerHour);
        }
        return place.hasSite() ? sites.findById(place.siteId()).map(SiteView::getPricePerHour) : Optional.empty();
    }
}
