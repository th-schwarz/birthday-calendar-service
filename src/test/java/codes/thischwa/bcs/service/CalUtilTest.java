package codes.thischwa.bcs.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import codes.thischwa.bcs.Contact;
import com.github.sardine.DavResource;
import com.github.sardine.Sardine;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URL;
import java.time.LocalDate;
import java.time.MonthDay;
import java.util.List;
import java.util.Map;
import net.fortuna.ical4j.model.component.VEvent;
import org.junit.jupiter.api.Test;

class CalUtilTest {

  @Test
  void testExtractContactsUuidFromEvent_WithoutVcfExtension() {
    String icsContent = """
        BEGIN:VCALENDAR
        VERSION:2.0
        PRODID:-//Test//Test//EN
        BEGIN:VEVENT
        UID:12345-abcde
        DTSTART;VALUE=DATE:20240415
        SUMMARY:Birthday
        END:VEVENT
        END:VCALENDAR
        """;
    VEvent event = parseEvent(icsContent);
    String uuid = CalUtil.extractContactsUuidFromEvent(event);
    assertEquals("12345-abcde", uuid);
  }

  @Test
  void testExtractContactsUuidFromEvent_MissingUid() {
    String icsContent = """
        BEGIN:VCALENDAR
        VERSION:2.0
        PRODID:-//Test//Test//EN
        BEGIN:VEVENT
        DTSTART;VALUE=DATE:20240415
        SUMMARY:Birthday
        END:VEVENT
        END:VCALENDAR
        """;
    VEvent event = parseEvent(icsContent);
    assertThrows(IllegalArgumentException.class, () ->
        CalUtil.extractContactsUuidFromEvent(event));
  }

  @Test
  void testIsBirthdayEquals_WithMonthDay() {
    String icsContent = """
        BEGIN:VCALENDAR
        VERSION:2.0
        PRODID:-//Test//Test//EN
        BEGIN:VEVENT
        UID:test-uid
        DTSTART;VALUE=DATE:20240415
        SUMMARY:Birthday
        END:VEVENT
        END:VCALENDAR
        """;
    VEvent event = parseEvent(icsContent);
    Contact contact = new Contact("uuid", "Test", "User", MonthDay.of(4, 15), "test@example.com");
    assertTrue(CalUtil.isBirthdayEquals(event, contact));
  }

  @Test
  void testIsBirthdayEquals_WithLocalDate() {
    String icsContent = """
        BEGIN:VCALENDAR
        VERSION:2.0
        PRODID:-//Test//Test//EN
        BEGIN:VEVENT
        UID:test-uid
        DTSTART;VALUE=DATE:19900415
        SUMMARY:Birthday
        END:VEVENT
        END:VCALENDAR
        """;
    VEvent event = parseEvent(icsContent);
    Contact contact = new Contact("uuid", "Test", "User", LocalDate.of(1990, 4, 15), "test@example.com");
    assertTrue(CalUtil.isBirthdayEquals(event, contact));
  }

  @Test
  void testIsBirthdayEquals_NotMatching() {
    String icsContent = """
        BEGIN:VCALENDAR
        VERSION:2.0
        PRODID:-//Test//Test//EN
        BEGIN:VEVENT
        UID:test-uid
        DTSTART;VALUE=DATE:20240415
        SUMMARY:Birthday
        END:VEVENT
        END:VCALENDAR
        """;
    VEvent event = parseEvent(icsContent);
    Contact contact = new Contact("uuid", "Test", "User", MonthDay.of(5, 15), "test@example.com");
    assertFalse(CalUtil.isBirthdayEquals(event, contact));
  }

  @Test
  void testCollectBirthdayEvents() throws Exception {
    Sardine sardine = mock(Sardine.class);
    String calUrl = "https://example.com/calendars/user/birthday/";

    DavResource resource1 = mock(DavResource.class);
    when(resource1.isDirectory()).thenReturn(false);
    when(resource1.getContentType()).thenReturn("text/calendar");
    when(resource1.getHref()).thenReturn(new URL("https://example.com/calendars/user/birthday/event1.ics").toURI());

    DavResource resource2 = mock(DavResource.class);
    when(resource2.isDirectory()).thenReturn(true);

    when(sardine.list(calUrl)).thenReturn(List.of(resource1, resource2));

    String icsContent = """
        BEGIN:VCALENDAR
        VERSION:2.0
        PRODID:-//Test//Test//EN
        BEGIN:VEVENT
        UID:test-uid
        DTSTART;VALUE=DATE:20240415
        CATEGORIES:BIRTHDAY
        SUMMARY:Birthday
        END:VEVENT
        END:VCALENDAR
        """;
    when(sardine.get(anyString())).thenReturn(new ByteArrayInputStream(icsContent.getBytes()));

    Map<VEvent, URL> events = CalUtil.collectBirthdayEvents(sardine, calUrl, "BIRTHDAY");

    assertEquals(1, events.size());
    assertNotNull(events.keySet().iterator().next());
  }

  @Test
  void testCollectBirthdayEvents_IgnoresEventsWithoutBirthdayCategory() throws Exception {
    Sardine sardine = mock(Sardine.class);
    String calUrl = "https://example.com/calendars/user/birthday/";

    DavResource birthdayResource = mock(DavResource.class);
    when(birthdayResource.isDirectory()).thenReturn(false);
    when(birthdayResource.getContentType()).thenReturn("text/calendar");
    when(birthdayResource.getHref()).thenReturn(new URL("https://example.com/calendars/user/birthday/birthday.ics").toURI());

    DavResource foreignResource = mock(DavResource.class);
    when(foreignResource.isDirectory()).thenReturn(false);
    when(foreignResource.getContentType()).thenReturn("text/calendar");
    when(foreignResource.getHref()).thenReturn(new URL("https://example.com/calendars/user/birthday/meeting.ics").toURI());

    when(sardine.list(calUrl)).thenReturn(List.of(birthdayResource, foreignResource));
    when(sardine.get("https://example.com/calendars/user/birthday/birthday.ics"))
        .thenReturn(new ByteArrayInputStream(calendarEvent("birthday", "Work,Birthday").getBytes()));
    when(sardine.get("https://example.com/calendars/user/birthday/meeting.ics"))
        .thenReturn(new ByteArrayInputStream(calendarEvent("meeting", "Birthdays").getBytes()));

    Map<VEvent, URL> events = CalUtil.collectBirthdayEvents(sardine, calUrl, "birthday");

    assertEquals(1, events.size());
    assertEquals("birthday", CalUtil.extractContactsUuidFromEvent(events.keySet().iterator().next()));
  }

  @Test
  void testCollectBirthdayEvents_UsesManagedMarkerWhenCategoryIsMissing() throws Exception {
    Sardine sardine = mock(Sardine.class);
    String calUrl = "https://example.com/calendars/user/birthday/";

    DavResource managedResource = mock(DavResource.class);
    when(managedResource.isDirectory()).thenReturn(false);
    when(managedResource.getContentType()).thenReturn("text/calendar");
    when(managedResource.getHref()).thenReturn(new URL(calUrl + "managed.ics").toURI());

    DavResource unmanagedResource = mock(DavResource.class);
    when(unmanagedResource.isDirectory()).thenReturn(false);
    when(unmanagedResource.getContentType()).thenReturn("text/calendar");
    when(unmanagedResource.getHref()).thenReturn(new URL(calUrl + "unmanaged.ics").toURI());

    when(sardine.list(calUrl)).thenReturn(List.of(managedResource, unmanagedResource));
    when(sardine.get("https://example.com/calendars/user/birthday/managed.ics"))
        .thenReturn(new ByteArrayInputStream(calendarEventWithMarker("managed", "TRUE").getBytes()));
    when(sardine.get("https://example.com/calendars/user/birthday/unmanaged.ics"))
        .thenReturn(new ByteArrayInputStream(calendarEventWithMarker("unmanaged", "FALSE").getBytes()));

    Map<VEvent, URL> events = CalUtil.collectBirthdayEvents(sardine, calUrl, "BIRTHDAY");

    assertEquals(1, events.size());
    VEvent event = events.keySet().iterator().next();
    assertEquals("managed", CalUtil.extractContactsUuidFromEvent(event));
    assertTrue(CalUtil.hasManagedMarker(event));
  }

  @Test
  void testHasManagedMarkerRequiresTrueValue() {
    VEvent managedEvent = parseEvent(calendarEventWithMarker("managed", "TRUE"));
    VEvent falseMarkerEvent = parseEvent(calendarEventWithMarker("unmanaged", "FALSE"));
    VEvent unmarkedEvent = parseEvent(calendarEvent("unmarked", "BIRTHDAY"));

    assertTrue(CalUtil.hasManagedMarker(managedEvent));
    assertFalse(CalUtil.hasManagedMarker(falseMarkerEvent));
    assertFalse(CalUtil.hasManagedMarker(unmarkedEvent));
  }

  @Test
  void testCollectBirthdayEvents_FiltersNonCalendarContent() throws Exception {
    Sardine sardine = mock(Sardine.class);
    String calUrl = "https://example.com/calendars/user/birthday/";

    DavResource resource1 = mock(DavResource.class);
    when(resource1.isDirectory()).thenReturn(false);
    when(resource1.getContentType()).thenReturn("text/plain");

    when(sardine.list(calUrl)).thenReturn(List.of(resource1));

    Map<VEvent, URL> events = CalUtil.collectBirthdayEvents(sardine, calUrl, "BIRTHDAY");

    assertEquals(0, events.size());
  }

  @Test
  void testCollectBirthdayEvents_NullContentTypeAndNullConvertedEvent() throws Exception {
    Sardine sardine = mock(Sardine.class);
    String calUrl = "https://example.com/calendars/user/birthday/";

    DavResource resourceWithoutContentType = mock(DavResource.class);
    when(resourceWithoutContentType.isDirectory()).thenReturn(false);
    when(resourceWithoutContentType.getContentType()).thenReturn(null);

    DavResource resourceWithoutEvent = mock(DavResource.class);
    when(resourceWithoutEvent.isDirectory()).thenReturn(false);
    when(resourceWithoutEvent.getContentType()).thenReturn("text/calendar");
    when(resourceWithoutEvent.getHref()).thenReturn(new URL("https://example.com/calendars/user/birthday/empty.ics").toURI());

    when(sardine.list(calUrl)).thenReturn(List.of(resourceWithoutContentType, resourceWithoutEvent));
    when(sardine.get("https://example.com/calendars/user/birthday/empty.ics")).thenReturn(null);

    Map<VEvent, URL> events = CalUtil.collectBirthdayEvents(sardine, calUrl, "BIRTHDAY");

    assertTrue(events.isEmpty());
  }

  @Test
  void testCollectBirthdayEvents_SkipsUnparseableResource() throws Exception {
    Sardine sardine = mock(Sardine.class);
    String calUrl = "https://example.com/calendars/user/birthday/";

    DavResource validResource = mock(DavResource.class);
    when(validResource.isDirectory()).thenReturn(false);
    when(validResource.getContentType()).thenReturn("text/calendar");
    when(validResource.getHref()).thenReturn(new URL(calUrl + "birthday.ics").toURI());

    DavResource invalidResource = mock(DavResource.class);
    when(invalidResource.isDirectory()).thenReturn(false);
    when(invalidResource.getContentType()).thenReturn("text/calendar");
    when(invalidResource.getHref()).thenReturn(new URL(calUrl + "invalid.ics").toURI());

    when(sardine.list(calUrl)).thenReturn(List.of(validResource, invalidResource));
    when(sardine.get("https://example.com/calendars/user/birthday/birthday.ics"))
        .thenReturn(new ByteArrayInputStream(calendarEvent("birthday", "BIRTHDAY").getBytes()));
    when(sardine.get("https://example.com/calendars/user/birthday/invalid.ics"))
        .thenReturn(new ByteArrayInputStream("INVALID CONTENT".getBytes()));

    Map<VEvent, URL> events = CalUtil.collectBirthdayEvents(sardine, calUrl, "BIRTHDAY");

    assertEquals(1, events.size());
    assertEquals("birthday", CalUtil.extractContactsUuidFromEvent(events.keySet().iterator().next()));
  }

  @Test
  void testHasCategory_RequiresExactIndividualValue() {
    VEvent multipleCategories = parseEvent(calendarEvent("multiple", "Work,Birthday"));
    VEvent partialCategory = parseEvent(calendarEvent("partial", "Birthdays"));

    assertTrue(CalUtil.hasCategory(multipleCategories, "birthday"));
    assertFalse(CalUtil.hasCategory(partialCategory, "BIRTHDAY"));
  }

  @Test
  void testConvert_ValidEvent() throws Exception {
    Sardine sardine = mock(Sardine.class);
    URL eventUrl = new URL("https://example.com/event.ics");

    String icsContent = """
        BEGIN:VCALENDAR
        VERSION:2.0
        PRODID:-//Test//Test//EN
        BEGIN:VEVENT
        UID:test-uid
        DTSTART;VALUE=DATE:20240415
        SUMMARY:Birthday
        END:VEVENT
        END:VCALENDAR
        """;
    when(sardine.get(eventUrl.toString())).thenReturn(new ByteArrayInputStream(icsContent.getBytes()));

    VEvent event = CalUtil.convert(sardine, eventUrl);

    assertNotNull(event);
    assertEquals("test-uid", CalUtil.extractContactsUuidFromEvent(event));
  }

  @Test
  void testConvert_IgnoresTimezoneComponent() throws Exception {
    Sardine sardine = mock(Sardine.class);
    URL eventUrl = new URL("https://example.com/event.ics");
    String icsContent = """
        BEGIN:VCALENDAR
        VERSION:2.0
        PRODID:-//Test//Test//EN
        BEGIN:VTIMEZONE
        TZID:America/New_York
        BEGIN:STANDARD
        DTSTART:19701101T020000
        TZOFFSETFROM:-0400
        TZOFFSETTO:-0500
        END:STANDARD
        END:VTIMEZONE
        BEGIN:VEVENT
        UID:test-uid
        DTSTART;TZID=America/New_York:20240415T090000
        SUMMARY:Birthday
        END:VEVENT
        END:VCALENDAR
        """;
    when(sardine.get(eventUrl.toString())).thenReturn(new ByteArrayInputStream(icsContent.getBytes()));

    VEvent event = CalUtil.convert(sardine, eventUrl);

    assertNotNull(event);
    assertEquals("test-uid", CalUtil.extractContactsUuidFromEvent(event));
  }

  @Test
  void testConvert_ReturnsMasterEventWhenRecurrenceHasException() throws Exception {
    Sardine sardine = mock(Sardine.class);
    URL eventUrl = new URL("https://example.com/event.ics");
    String icsContent = """
        BEGIN:VCALENDAR
        VERSION:2.0
        PRODID:-//Test//Test//EN
        BEGIN:VEVENT
        UID:series-uid
        DTSTART:20240415T090000Z
        RRULE:FREQ=WEEKLY
        SUMMARY:Weekly meeting
        END:VEVENT
        BEGIN:VEVENT
        UID:series-uid
        RECURRENCE-ID:20240422T090000Z
        DTSTART:20240422T100000Z
        SUMMARY:Rescheduled meeting
        END:VEVENT
        END:VCALENDAR
        """;
    when(sardine.get(eventUrl.toString())).thenReturn(new ByteArrayInputStream(icsContent.getBytes()));

    VEvent event = CalUtil.convert(sardine, eventUrl);

    assertNotNull(event);
    assertEquals("Weekly meeting", event.getSummary().getValue());
  }

  @Test
  void testConvert_NullInputStream() throws Exception {
    Sardine sardine = mock(Sardine.class);
    URL eventUrl = new URL("https://example.com/event.ics");

    when(sardine.get(eventUrl.toString())).thenReturn(null);

    VEvent event = CalUtil.convert(sardine, eventUrl);

    assertNull(event);
  }

  @Test
  void testConvert_MultipleComponents() throws Exception {
    Sardine sardine = mock(Sardine.class);
    URL eventUrl = new URL("https://example.com/event.ics");

    String icsContent = """
        BEGIN:VCALENDAR
        VERSION:2.0
        PRODID:-//Test//Test//EN
        BEGIN:VEVENT
        UID:test-uid-1
        DTSTART;VALUE=DATE:20240415
        SUMMARY:Birthday 1
        END:VEVENT
        BEGIN:VEVENT
        UID:test-uid-2
        DTSTART;VALUE=DATE:20240416
        SUMMARY:Birthday 2
        END:VEVENT
        END:VCALENDAR
        """;
    when(sardine.get(eventUrl.toString())).thenReturn(new ByteArrayInputStream(icsContent.getBytes()));

    assertThrows(IllegalArgumentException.class, () ->
        CalUtil.convert(sardine, eventUrl));
  }

  @Test
  void testConvert_InvalidIcsContent() throws Exception {
    Sardine sardine = mock(Sardine.class);
    URL eventUrl = new URL("https://example.com/event.ics");

    String icsContent = "INVALID CONTENT";
    when(sardine.get(eventUrl.toString())).thenReturn(new ByteArrayInputStream(icsContent.getBytes()));

    assertThrows(IllegalArgumentException.class, () ->
        CalUtil.convert(sardine, eventUrl));
  }

  @Test
  void testConvert_IOException() throws Exception {
    Sardine sardine = mock(Sardine.class);
    URL eventUrl = new URL("https://example.com/event.ics");

    when(sardine.get(eventUrl.toString())).thenThrow(new IOException("Network error"));

    assertThrows(IllegalArgumentException.class, () ->
        CalUtil.convert(sardine, eventUrl));
  }

  private VEvent parseEvent(String icsContent) {
    try {
      net.fortuna.ical4j.data.CalendarBuilder builder = new net.fortuna.ical4j.data.CalendarBuilder();
      net.fortuna.ical4j.model.Calendar calendar = builder.build(new ByteArrayInputStream(icsContent.getBytes()));
      return (VEvent) calendar.getComponents().get(0);
    } catch (Exception e) {
      throw new RuntimeException(e);
    }
  }

  private String calendarEvent(String uid, String category) {
    return """
        BEGIN:VCALENDAR
        VERSION:2.0
        PRODID:-//Test//Test//EN
        BEGIN:VEVENT
        UID:%s
        DTSTART;VALUE=DATE:20240415
        CATEGORIES:%s
        SUMMARY:Event
        END:VEVENT
        END:VCALENDAR
        """.formatted(uid, category);
  }

  private String calendarEventWithMarker(String uid, String markerValue) {
    return """
        BEGIN:VCALENDAR
        VERSION:2.0
        PRODID:-//Test//Test//EN
        BEGIN:VEVENT
        UID:%s
        DTSTART;VALUE=DATE:20240415
        X-BCS-MANAGED:%s
        SUMMARY:Event
        END:VEVENT
        END:VCALENDAR
        """.formatted(uid, markerValue);
  }
}
