package codes.thischwa.bcs.service;

import static codes.thischwa.bcs.service.CalHandler.CALENDAR_CONTENT_TYPE;

import codes.thischwa.bcs.Contact;
import com.github.sardine.DavResource;
import com.github.sardine.Sardine;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URL;
import java.time.temporal.Temporal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import lombok.extern.slf4j.Slf4j;
import net.fortuna.ical4j.data.CalendarBuilder;
import net.fortuna.ical4j.data.ParserException;
import net.fortuna.ical4j.model.Calendar;
import net.fortuna.ical4j.model.Property;
import net.fortuna.ical4j.model.component.VEvent;
import net.fortuna.ical4j.model.property.Categories;
import net.fortuna.ical4j.model.property.DtStart;
import net.fortuna.ical4j.model.property.Uid;
import org.jspecify.annotations.Nullable;

/**
 * Utility class providing methods to work with calendar events and contacts.
 */
@Slf4j
public class CalUtil {

  public static final String MANAGED_PROPERTY = "X-BCS-MANAGED";
  public static final String MANAGED_VALUE = "TRUE";

  private CalUtil() {
  }

  /**
   * Extracts the UUID of a contact from the provided calendar event.
   * This method attempts to retrieve the value of the UID property from the event.
   * If the UID property is not available, an exception is thrown.
   *
   * @param event the VEvent object from which the contact's UUID is to be extracted
   * @return the contact's UUID as a string
   * @throws IllegalArgumentException if the UID property is not found in the event
   */
  public static String extractContactsUuidFromEvent(VEvent event) {
    try {
      Property p = event.getProperty(Uid.UID).orElseThrow();
      return p.getValue();
    } catch (NoSuchElementException e) {
      throw new IllegalArgumentException(e);
    }
  }

  /**
   * Checks if the specified event corresponds to the contact's birthday.
   *
   * @param bdEvent the VEvent object to be checked
   * @param contact the Contact object whose birthday is to be compared against the event
   * @return true if the event date matches the contact's birthday, false otherwise
   */
  public static boolean isBirthdayEquals(VEvent bdEvent, Contact contact) {
    DtStart<Temporal> dtStart = bdEvent.getDateTimeStart();
    Temporal eventBirthday = dtStart.getDate();
    return TemporalUtil.isSameBirthday(contact.birthday(), eventBirthday);
  }

  /**
   * Collects and returns a map of birthday events along with their corresponding URLs from a calendar resource.
   * The method processes the provided calendar URL to list all entries, filters for calendar content,
   * and attempts to parse and convert events marked as managed by BCS into VEvent objects.
   *
   * @param sardine the Sardine HTTP client used for interacting with the DAV server
   * @param calUrl  the URL of the calendar resource to scan for events
   * @param category the category identifying events managed by BCS
   * @return a map where the key is the VEvent object representing a birthday event,
   *     and the value is the URL of the corresponding calendar entry
   * @throws IOException if an I/O error occurs during interaction with the remote server
   */
  public static Map<VEvent, URL> collectBirthdayEvents(Sardine sardine, String calUrl, String category)
      throws IOException {
    Map<VEvent, URL> events = new HashMap<>();
    List<DavResource> davResources = sardine.list(calUrl);
    davResources = davResources.stream().filter(e -> !e.isDirectory()).toList();
    for (DavResource davResource : davResources) {
      String contentType = davResource.getContentType();
      if (contentType != null && contentType.contains(CALENDAR_CONTENT_TYPE)) {
        URL eventUrl = URI.create(NetUtil.getBaseUrl(calUrl) + davResource.getHref().getRawPath()).toURL();
        try {
          VEvent event = convert(sardine, eventUrl);
          if (event != null && isManagedEvent(event, category)) {
            events.put(event, eventUrl);
          }
        } catch (RuntimeException e) {
          log.warn("Skipping calendar resource {} because it could not be parsed: {}", eventUrl, e.getMessage());
        }
      }
    }
    return events;
  }

  /**
   * Checks whether an event has the configured category as an individual category value.
   *
   * @param event the event to check
   * @param category the category identifying events managed by BCS
   * @return true if the event has the category, false otherwise
   */
  public static boolean hasCategory(VEvent event, String category) {
    if (category == null || category.isBlank()) {
      return false;
    }
    String expectedCategory = category.trim();
    return event.getProperties().stream()
        .filter(Categories.class::isInstance)
        .map(Categories.class::cast)
        .flatMap(categories -> categories.getCategories().getTexts().stream())
        .anyMatch(value -> value.trim().equalsIgnoreCase(expectedCategory));
  }

  /**
   * Checks whether an event carries the BCS managed marker.
   *
   * @param event the event to check
   * @return true if the event has the BCS managed marker set to {@code TRUE}
   */
  public static boolean hasManagedMarker(VEvent event) {
    return event.getProperties().stream()
        .filter(property -> MANAGED_PROPERTY.equalsIgnoreCase(property.getName()))
        .anyMatch(property -> property.getValue() != null
            && MANAGED_VALUE.equalsIgnoreCase(property.getValue().trim()));
  }

  /**
   * Checks whether an event is managed by BCS, using the explicit marker or the legacy category.
   *
   * @param event the event to check
   * @param category the category identifying legacy BCS events
   * @return true if the event has the BCS managed marker or configured category
   */
  public static boolean isManagedEvent(VEvent event, String category) {
    return hasManagedMarker(event) || hasCategory(event, category);
  }

  /**
   * Converts an event behindURL into a VEvent object by retrieving and parsing the content using the provided Sardine client.
   * This method fetches the data from the given URL, processes it as an iCalendar object, and extracts the VEvent component.
   * Non-event components are ignored. If multiple events are present, the recurring master event is returned.
   * If the data cannot be parsed or contains multiple unrelated events, an exception is thrown.
   *
   * @param sardine  the Sardine HTTP client used to interact with the DAV server
   * @param eventUrl the URL of the calendar event to be converted into a VEvent object
   * @return a VEvent object if successfully parsed and found, or null if no event could be parsed
   * @throws IllegalArgumentException if the URL content cannot be parsed, the data is invalid,
   *                                  or it contains multiple unrelated events
   */
  public static @Nullable VEvent convert(Sardine sardine, URL eventUrl)
      throws IllegalArgumentException {
    try (InputStream inputStream = sardine.get(eventUrl.toString())) {
      if (inputStream != null) {
        // Parse the iCalendar content
        CalendarBuilder builder = new CalendarBuilder();
        Calendar calendar = builder.build(inputStream);
        List<VEvent> events = calendar.getComponents().stream()
            .filter(VEvent.class::isInstance)
            .map(VEvent.class::cast)
            .toList();
        if (events.isEmpty()) {
          return null;
        }
        if (events.size() == 1) {
          return events.get(0);
        }
        List<VEvent> masterEvents = events.stream()
            .filter(event -> event.getProperty(Property.RECURRENCE_ID).isEmpty())
            .toList();
        if (masterEvents.size() == 1) {
          return masterEvents.get(0);
        }
        throw new IllegalArgumentException("Unexpected number of unrelated events: " + events.size()
            + " for URL: " + eventUrl + " (expected: 1 master event)");
      }
    } catch (ParserException | IOException e) {
      throw new IllegalArgumentException(e);
    }
    return null;
  }
}
