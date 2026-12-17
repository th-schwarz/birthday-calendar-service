package codes.thischwa.bcs.service;

import codes.thischwa.bcs.Contact;
import codes.thischwa.bcs.conf.BcsConf;
import codes.thischwa.bcs.conf.DavConf;
import codes.thischwa.bcs.conf.EventConf;
import com.github.sardine.Sardine;
import com.github.sardine.impl.SardineException;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.Month;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import net.fortuna.ical4j.model.Calendar;
import net.fortuna.ical4j.model.Property;
import net.fortuna.ical4j.model.Recur;
import net.fortuna.ical4j.model.component.VAlarm;
import net.fortuna.ical4j.model.component.VEvent;
import net.fortuna.ical4j.model.property.Action;
import net.fortuna.ical4j.model.property.CalScale;
import net.fortuna.ical4j.model.property.Categories;
import net.fortuna.ical4j.model.property.Description;
import net.fortuna.ical4j.model.property.ProdId;
import net.fortuna.ical4j.model.property.RRule;
import net.fortuna.ical4j.model.property.Status;
import net.fortuna.ical4j.model.property.Summary;
import net.fortuna.ical4j.model.property.Transp;
import net.fortuna.ical4j.model.property.Uid;
import net.fortuna.ical4j.model.property.Version;
import net.fortuna.ical4j.model.property.XProperty;
import net.fortuna.ical4j.transform.recurrence.Frequency;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * The CalHandler class is responsible for managing calendar-related operations, including clearing
 * remote calendars and uploading calendar events for specific individuals. This class leverages
 * WebDAV for remote calendar management and utilizes configurations for event and calendar
 * properties.
 */
@Service
@Slf4j
public class CalHandler {

  public static final String CALENDAR_CONTENT_TYPE = "text/calendar";
  private static final Pattern VALID_IDENTIFIER = Pattern.compile("[A-Za-z0-9._~@+=-]+");
  private final BcsConf conf;
  private final EventConf eventConf;
  private final DavConf davConf;
  private final SardineInitializer sardineInitializer;

  private record ExistingEvent(VEvent event, URL uri) {}

  private record ExistingEventData(Map<String, ExistingEvent> existingEvents) {}

  /**
   * Constructor for the CalHandler class.
   *
   * @param conf               The configuration object containing settings for the BCG system.
   * @param eventConf          The configuration object for defining event-related settings.
   * @param davConf            The configuration object containing WebDAV user and password
   *                           details.
   * @param sardineInitializer The initializer for {@link Sardine}.
   */
  CalHandler(BcsConf conf, EventConf eventConf, DavConf davConf,
             SardineInitializer sardineInitializer) {
    this.conf = conf;
    this.eventConf = eventConf;
    this.davConf = davConf;
    this.sardineInitializer = sardineInitializer;
  }

  void syncEventsWithBirthdayChanges(List<Contact> contacts) throws IOException {
    sardineInitializer.requireAccess();
    Sardine sardine = sardineInitializer.getSardine();
    log.info("Syncing birthday events of {} contacts.", contacts.size());

    Map<VEvent, URL> allBirthdayEvents = CalUtil.collectBirthdayEvents(sardine,
        davConf.getCalDavUri().toString(), conf.calendarCategory());
    ExistingEventData eventData = buildExistingEventData(allBirthdayEvents);

    deleteOutdatedEvents(sardine, contacts, eventData);
    List<Contact> changedPeople = findChangedContacts(contacts, eventData.existingEvents());

    if (changedPeople.isEmpty()) {
      log.info("No birthday events to update found. Sync stopped.");
      return;
    }

    updateChangedEvents(sardine, changedPeople, eventData.existingEvents());
  }

  private ExistingEventData buildExistingEventData(Map<VEvent, URL> allBirthdayEvents) {
    Map<String, ExistingEvent> existingEvents = new HashMap<>();

    for (Map.Entry<VEvent, URL> entry : allBirthdayEvents.entrySet()) {
      String uuid = CalUtil.extractContactsUuidFromEvent(entry.getKey());
      existingEvents.put(uuid, new ExistingEvent(entry.getKey(), entry.getValue()));
    }

    return new ExistingEventData(existingEvents);
  }

  private void deleteOutdatedEvents(Sardine sardine, List<Contact> contacts, ExistingEventData eventData) {
    Map<String, Contact> existingContacts = new HashMap<>();
    contacts.forEach(contact -> existingContacts.put(contact.identifier(), contact));

    eventData.existingEvents().forEach((eventUuid, existingEvent) -> {
      if (!existingContacts.containsKey(eventUuid)) {
        deleteEvent(sardine, existingEvent.uri());
      }
    });
  }

  private void deleteEvent(Sardine sardine, URL eventUri) {
    try {
      sardine.delete(eventUri.toString());
      log.debug("Deleted outdated event: {}", eventUri.getPath());
    } catch (IOException e) {
      log.error("Failed to delete outdated event: {}", eventUri.getPath(), e);
    }
  }

  private List<Contact> findChangedContacts(List<Contact> contacts, Map<String, ExistingEvent> existingEvents) {
    List<Contact> changedPeople = new ArrayList<>();

    for (Contact contact : contacts) {
      ExistingEvent existingEvent = existingEvents.get(contact.identifier());
      if (existingEvent == null || !CalUtil.hasManagedMarker(existingEvent.event())
          || !CalUtil.isBirthdayEquals(existingEvent.event(), contact)
          || !isContentEquals(existingEvent.event(), contact)) {
        changedPeople.add(contact);
        log.debug("Found new or updated event for: {}", contact.getFullName());
      }
    }

    return changedPeople;
  }

  private boolean isContentEquals(VEvent event, Contact contact) {
    String summary = event.getProperty(Property.SUMMARY).map(Property::getValue).orElse(null);
    String description = event.getProperty(Property.DESCRIPTION).map(Property::getValue).orElse(null);
    return Objects.equals(summary, eventConf.generateSummary(contact))
        && Objects.equals(description, eventConf.generateDescription(contact));
  }

  private void updateChangedEvents(Sardine sardine, List<Contact> changedPeople,
                                   Map<String, ExistingEvent> existingEvents) {
    for (Contact contact : changedPeople) {
      String uuid = contact.identifier();
      if (!isValidIdentifier(uuid)) {
        log.warn("Skipping contact with invalid identifier: {}", uuid);
        continue;
      }
      Calendar personCal = buildBirthdayCalendar(contact);
      ExistingEvent existingEvent = existingEvents.get(uuid);
      String eventUrl = existingEvent == null
          ? davConf.getCalDavUri().resolve(uuid + ".ics").toString() : existingEvent.uri().toString();
      try {
        uploadSingleEvent(sardine, personCal, eventUrl, existingEvent == null);
        log.info("Added or updated event for: {}", contact.getFullName());
      } catch (IOException e) {
        if (e instanceof SardineException sardineException && sardineException.getStatusCode() == 412) {
          log.warn("Birthday event already exists at {}; it was not overwritten.", eventUrl);
        } else {
          log.warn("Failed to upload birthday event to {}: {}", eventUrl, e.getMessage());
        }
      }
    }
  }

  private boolean isValidIdentifier(@Nullable String identifier) {
    return identifier != null && !identifier.equals(".") && !identifier.equals("..")
        && VALID_IDENTIFIER.matcher(identifier).matches();
  }

  private Calendar buildBirthdayCalendar(Contact contact) {
    Version version = new Version();
    version.setValue(Version.VALUE_2_0);
    Calendar calendar = new Calendar();
    calendar.add(new ProdId(conf.getProdId()));
    calendar.add(version);
    calendar.add(new CalScale(CalScale.VALUE_GREGORIAN)); //

    VEvent birthdayEvent = buildBirthdayEvent(contact);
    calendar.add(birthdayEvent);
    return calendar;
  }

  private Summary buildSummary(Contact contact) {
    String summary = eventConf.generateSummary(contact);
    return new Summary(summary);
  }

  /**
   * Builds a VEvent instance for a specified person's birthday. The event is annually repeated.
   *
   * @param contact the Person object containing the birthday and other related information
   * @return the constructed VEvent representing the person's birthday
   */
  private VEvent buildBirthdayEvent(Contact contact) {
    Objects.requireNonNull(contact.birthday(), "Contact birthday must not be null.");
    Summary summary = buildSummary(contact);
    final String description = eventConf.generateDescription(contact);

    // Create the birthday event as an all-day event
    LocalDate birthday = TemporalUtil.toEventDate(contact.birthday());
    VEvent birthdayEvent =
        new VEvent(birthday, Duration.ofDays(1), summary.getValue());

    // add the UID
    assert contact.identifier() != null;
    birthdayEvent.add(new Uid(contact.identifier()));

    // add the repetition rule
    Recur.Builder<LocalDate> recurrence = new Recur.Builder<LocalDate>().frequency(Frequency.YEARLY);
    if (birthday.getMonthValue() == Month.FEBRUARY.getValue() && birthday.getDayOfMonth() == 29) {
      recurrence.monthList(net.fortuna.ical4j.model.Month.from(Month.FEBRUARY)).monthDayList(-1);
    }
    birthdayEvent.add(new RRule<>(recurrence.build()));

    if (eventConf.getAlarmDuration() != null) {
      // build and add an alarm with negative duration (trigger before event)
      VAlarm alarm = new VAlarm(eventConf.getAlarmDuration());
      alarm.add(new Action(Action.VALUE_DISPLAY));
      alarm.add(new Description(description));
      alarm.add(summary);
      birthdayEvent.add(alarm);
    }

    // add other properties
    birthdayEvent.add(new Categories(conf.calendarCategory()));
    birthdayEvent.add(new XProperty(CalUtil.MANAGED_PROPERTY, CalUtil.MANAGED_VALUE));
    birthdayEvent.add(new Transp(Transp.VALUE_TRANSPARENT));
    birthdayEvent.add(new Description(description));
    birthdayEvent.add(new Status(Status.VALUE_CONFIRMED));
    return birthdayEvent;
  }

  private void uploadSingleEvent(Sardine sardine, Calendar calendar, String eventUrl, boolean createOnly)
      throws IOException {
    String eventContent = calendar.toString();
    // Use byte[] upload to ensure Content-Length is set (some servers reject chunked) and send a minimal Content-Type
    byte[] bytes = eventContent.getBytes(StandardCharsets.UTF_8);
    if (createOnly) {
      sardineInitializer.createIfAbsent(eventUrl, bytes, CALENDAR_CONTENT_TYPE);
    } else {
      sardine.put(eventUrl, bytes, CALENDAR_CONTENT_TYPE);
    }
    log.debug("Uploaded birthday event to {}", eventUrl);
  }

  @PreDestroy
  void closeSardineClient() {
    sardineInitializer.close();
  }
}
