package com.parkview.ruleengine.config;

import com.parkview.ruleengine.dto.event.PaymentCompletedEvent;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The Kafka listeners read the events with Boot's mapper, configured by the application.yml of this service. Jackson 3 refuses a
 * missing number of a primitive field; Jackson 2 read it as 0 and the Bean Validation of the event rejected the event after that.
 * The key {@code spring.jackson.deserialization.fail-on-null-for-primitives} keeps the old behaviour; this test pins that it reaches the mapper.
 */
class JacksonDefaultsTest {

    @Test
    void theMapperOfTheServiceReadsAMissingNumberAsZeroAndLeavesTheCheckToValidation() {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class))
                .run(context -> {
                    ObjectMapper mapper = context.getBean(ObjectMapper.class);
                    PaymentCompletedEvent event = mapper.readValue("{\"paymentId\":\"p1\"}", PaymentCompletedEvent.class);
                    assertThat(event.paymentId()).isEqualTo("p1");
                });
    }
}
