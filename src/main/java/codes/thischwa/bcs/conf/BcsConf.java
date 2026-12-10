package codes.thischwa.bcs.conf;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Configuration properties for the BCS application. These properties are mapped from configuration
 * sources with the prefix `bcs`.
 *
 * @param product          The name of the product being configured.
 * @param calendarCategory The category of the calendar.
 * @param cron             The cron expression for scheduling tasks.
 * @param runOnStart       A flag indicating whether the associated task should run on application
 *                         startup.
 */
@Validated
@ConfigurationProperties(prefix = "bcs")
public record BcsConf(
    @NotBlank String product,
    @NotBlank String calendarCategory,
    @NotBlank String cron,
    boolean runOnStart) {

  public String getProdId() {
    return String.format("-//%s//iCal4j 1.0//EN", product);
  }
}
