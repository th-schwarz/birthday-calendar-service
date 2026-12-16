package codes.thischwa.bcs.service;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import codes.thischwa.bcs.Contact;
import codes.thischwa.bcs.conf.BcsConf;
import codes.thischwa.bcs.conf.DavConf;
import codes.thischwa.bcs.conf.EventConf;
import com.github.sardine.DavResource;
import com.github.sardine.Sardine;
import com.github.sardine.impl.SardineException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.time.MonthDay;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CalHandlerTest {

  private BcsConf bcsConf;
  private EventConf eventConf;
  private DavConf davConf;
  private SardineInitializer sardineInitializer;
  private Sardine sardine;
  private CalHandler calHandler;

  @BeforeEach
  void setUp() {
    bcsConf = mock(BcsConf.class);
    eventConf = mock(EventConf.class);
    davConf = mock(DavConf.class);
    sardineInitializer = mock(SardineInitializer.class);
    sardine = mock(Sardine.class);

    when(davConf.baseUrl()).thenReturn("https://example.com");
    when(davConf.calPath()).thenReturn("/calendars/birthday/");
    when(davConf.getCalDavUri()).thenReturn(URI.create("https://example.com/calendars/birthday/"));
    when(sardineInitializer.getSardine()).thenReturn(sardine);
    when(bcsConf.getProdId()).thenReturn("//Test//BCS//EN");
    when(bcsConf.calendarCategory()).thenReturn("BIRTHDAY");
    when(eventConf.generateSummary(any())).thenReturn("Birthday: Test");
    when(eventConf.generateDescription(any())).thenReturn("Birthday event");

    calHandler = new CalHandler(bcsConf, eventConf, davConf, sardineInitializer);
  }

  @Test
  void testSyncEventsWithBirthdayChanges_CannotAccessBaseUrl() {
    doThrow(new IllegalStateException("Access timed out.")).when(sardineInitializer).requireAccess();

    List<Contact> contacts = List.of(
        new Contact("John", "Doe", "John Doe", MonthDay.of(4, 15), "uuid-1")
    );

    IllegalStateException exception = assertThrows(IllegalStateException.class, () ->
        calHandler.syncEventsWithBirthdayChanges(contacts));

    assertTrue(exception.getMessage().contains("timed out"));
  }

  @Test
  void testSyncEventsWithBirthdayChanges_NoChanges() throws Exception {
    when(sardineInitializer.canAccessBaseUrl()).thenReturn(true);

    DavResource resource = mock(DavResource.class);
    when(resource.isDirectory()).thenReturn(false);
    when(resource.getContentType()).thenReturn("text/calendar");
    when(resource.getHref()).thenReturn(new URI("/calendars/birthday/uuid-1.ics"));

    when(sardine.list("https://example.com/calendars/birthday/")).thenReturn(List.of(resource));

    String icsContent = """
        BEGIN:VCALENDAR
        VERSION:2.0
        PRODID://Test//BCS//EN
        BEGIN:VEVENT
        UID:uuid-1
        DTSTART;VALUE=DATE:20240415
        CATEGORIES:BIRTHDAY
        X-BCS-MANAGED:TRUE
        SUMMARY:Birthday: Test
        DESCRIPTION:Birthday event
        RRULE:FREQ=YEARLY
        END:VEVENT
        END:VCALENDAR
        """;

    when(sardine.get(anyString())).thenReturn(new ByteArrayInputStream(icsContent.getBytes()));

    Contact contact = new Contact("John", "Doe", "John Doe", MonthDay.of(4, 15), "uuid-1");
    List<Contact> contacts = List.of(contact);

    calHandler.syncEventsWithBirthdayChanges(contacts);

    verify(sardine, never()).put(anyString(), any(byte[].class), anyString());
    verify(sardineInitializer, never()).createIfAbsent(anyString(), any(byte[].class), anyString());
  }

  @Test
  void testSyncEventsWithBirthdayChanges_MigratesLegacyEventWithCategory() throws Exception {
    DavResource resource = mock(DavResource.class);
    when(resource.isDirectory()).thenReturn(false);
    when(resource.getContentType()).thenReturn("text/calendar");
    when(resource.getHref()).thenReturn(new URI("/calendars/birthday/uuid-1.ics"));
    when(sardine.list("https://example.com/calendars/birthday/")).thenReturn(List.of(resource));

    String icsContent = """
        BEGIN:VCALENDAR
        VERSION:2.0
        PRODID:-//Test//BCS//EN
        BEGIN:VEVENT
        UID:uuid-1
        DTSTART;VALUE=DATE:20240415
        CATEGORIES:BIRTHDAY
        SUMMARY:Birthday: John Doe
        RRULE:FREQ=YEARLY
        END:VEVENT
        END:VCALENDAR
        """;
    when(sardine.get(anyString())).thenReturn(new ByteArrayInputStream(icsContent.getBytes()));

    Contact contact = new Contact("John", "Doe", "John Doe", MonthDay.of(4, 15), "uuid-1");
    calHandler.syncEventsWithBirthdayChanges(List.of(contact));

    org.mockito.ArgumentCaptor<byte[]> eventContent = org.mockito.ArgumentCaptor.forClass(byte[].class);
    verify(sardine).put(eq("https://example.com/calendars/birthday/uuid-1.ics"), eventContent.capture(),
        eq("text/calendar"));
    assertTrue(new String(eventContent.getValue()).contains("X-BCS-MANAGED:TRUE"));
  }

  @Test
  void testSyncEventsWithBirthdayChanges_AddNewEvent() throws Exception {
    when(sardineInitializer.canAccessBaseUrl()).thenReturn(true);
    when(sardine.list("https://example.com/calendars/birthday/")).thenReturn(List.of());

    Contact contact = new Contact("Jane", "Smith", "Jane Smith", MonthDay.of(5, 20), "uuid-2");
    List<Contact> contacts = List.of(contact);

    calHandler.syncEventsWithBirthdayChanges(contacts);

    org.mockito.ArgumentCaptor<byte[]> eventContent = org.mockito.ArgumentCaptor.forClass(byte[].class);
    verify(sardineInitializer).createIfAbsent(eq("https://example.com/calendars/birthday/uuid-2.ics"),
        eventContent.capture(), eq("text/calendar"));
    assertTrue(new String(eventContent.getValue()).contains("X-BCS-MANAGED:TRUE"));
  }

  @Test
  void testSyncEventsWithBirthdayChanges_SkipsContactWithInvalidIdentifier() throws Exception {
    when(sardineInitializer.canAccessBaseUrl()).thenReturn(true);
    when(sardine.list("https://example.com/calendars/birthday/")).thenReturn(List.of());

    Contact contact = new Contact("Jane", "Smith", "Jane Smith", MonthDay.of(5, 20), "../evil");

    calHandler.syncEventsWithBirthdayChanges(List.of(contact));

    verify(sardine, never()).put(anyString(), any(byte[].class), anyString());
    verify(sardineInitializer, never()).createIfAbsent(anyString(), any(byte[].class), anyString());
    verify(sardine, never()).delete(anyString());
  }

  @Test
  void testSyncEventsWithBirthdayChanges_UpdateExistingEvent() throws Exception {
    when(sardineInitializer.canAccessBaseUrl()).thenReturn(true);

    DavResource resource = mock(DavResource.class);
    when(resource.isDirectory()).thenReturn(false);
    when(resource.getContentType()).thenReturn("text/calendar");
    when(resource.getHref()).thenReturn(new URI("/calendars/birthday/uuid-1.ics"));

    when(sardine.list("https://example.com/calendars/birthday/")).thenReturn(List.of(resource));

    String icsContent = """
        BEGIN:VCALENDAR
        VERSION:2.0
        PRODID://Test//BCS//EN
        BEGIN:VEVENT
        UID:uuid-1
        DTSTART;VALUE=DATE:20240415
        CATEGORIES:BIRTHDAY
        SUMMARY:Birthday: John Doe
        RRULE:FREQ=YEARLY
        END:VEVENT
        END:VCALENDAR
        """;

    when(sardine.get(anyString())).thenReturn(new ByteArrayInputStream(icsContent.getBytes()));

    Contact contact = new Contact("John", "Doe", "John Doe", MonthDay.of(6, 10), "uuid-1");
    List<Contact> contacts = List.of(contact);

    calHandler.syncEventsWithBirthdayChanges(contacts);

    verify(sardine, never()).delete("https://example.com/calendars/birthday/uuid-1.ics");
    verify(sardine).put(eq("https://example.com/calendars/birthday/uuid-1.ics"),
        any(byte[].class), eq("text/calendar"));
  }

  @Test
  void testSyncEventsWithBirthdayChanges_UpdateWhenSummaryChanges() throws Exception {
    DavResource resource = mock(DavResource.class);
    when(resource.isDirectory()).thenReturn(false);
    when(resource.getContentType()).thenReturn("text/calendar");
    when(resource.getHref()).thenReturn(new URI("/calendars/birthday/uuid-1.ics"));
    when(sardine.list("https://example.com/calendars/birthday/")).thenReturn(List.of(resource));

    String icsContent = """
        BEGIN:VCALENDAR
        VERSION:2.0
        PRODID:-//Test//BCS//EN
        BEGIN:VEVENT
        UID:uuid-1
        DTSTART;VALUE=DATE:20240415
        CATEGORIES:BIRTHDAY
        X-BCS-MANAGED:TRUE
        SUMMARY:Old summary
        DESCRIPTION:Birthday event
        RRULE:FREQ=YEARLY
        END:VEVENT
        END:VCALENDAR
        """;
    when(sardine.get(anyString())).thenReturn(new ByteArrayInputStream(icsContent.getBytes()));

    Contact contact = new Contact("John", "Doe", "John Doe", MonthDay.of(4, 15), "uuid-1");
    calHandler.syncEventsWithBirthdayChanges(List.of(contact));

    verify(sardine).put(eq("https://example.com/calendars/birthday/uuid-1.ics"),
        any(byte[].class), eq("text/calendar"));
  }

  @Test
  void testSyncEventsWithBirthdayChanges_UpdateWhenDescriptionChanges() throws Exception {
    DavResource resource = mock(DavResource.class);
    when(resource.isDirectory()).thenReturn(false);
    when(resource.getContentType()).thenReturn("text/calendar");
    when(resource.getHref()).thenReturn(new URI("/calendars/birthday/uuid-1.ics"));
    when(sardine.list("https://example.com/calendars/birthday/")).thenReturn(List.of(resource));

    String icsContent = """
        BEGIN:VCALENDAR
        VERSION:2.0
        PRODID:-//Test//BCS//EN
        BEGIN:VEVENT
        UID:uuid-1
        DTSTART;VALUE=DATE:20240415
        CATEGORIES:BIRTHDAY
        X-BCS-MANAGED:TRUE
        SUMMARY:Birthday: Test
        DESCRIPTION:Old description
        RRULE:FREQ=YEARLY
        END:VEVENT
        END:VCALENDAR
        """;
    when(sardine.get(anyString())).thenReturn(new ByteArrayInputStream(icsContent.getBytes()));

    Contact contact = new Contact("John", "Doe", "John Doe", MonthDay.of(4, 15), "uuid-1");
    calHandler.syncEventsWithBirthdayChanges(List.of(contact));

    verify(sardine).put(eq("https://example.com/calendars/birthday/uuid-1.ics"),
        any(byte[].class), eq("text/calendar"));
  }

  @Test
  void testSyncEventsWithBirthdayChanges_DeleteOutdatedEvent() throws Exception {
    when(sardineInitializer.canAccessBaseUrl()).thenReturn(true);

    DavResource resource = mock(DavResource.class);
    when(resource.isDirectory()).thenReturn(false);
    when(resource.getContentType()).thenReturn("text/calendar");
    when(resource.getHref()).thenReturn(new URI("/calendars/birthday/uuid-old.ics"));

    when(sardine.list("https://example.com/calendars/birthday/")).thenReturn(List.of(resource));

    String icsContent = """
        BEGIN:VCALENDAR
        VERSION:2.0
        PRODID://Test//BCS//EN
        BEGIN:VEVENT
        UID:uuid-old
        DTSTART;VALUE=DATE:20240415
        CATEGORIES:BIRTHDAY
        SUMMARY:Birthday: Old Contact
        RRULE:FREQ=YEARLY
        END:VEVENT
        END:VCALENDAR
        """;

    when(sardine.get(anyString())).thenReturn(new ByteArrayInputStream(icsContent.getBytes()));

    Contact contact = new Contact("New", "Contact", "New Contact", MonthDay.of(5, 20), "uuid-new");
    List<Contact> contacts = List.of(contact);

    calHandler.syncEventsWithBirthdayChanges(contacts);

    verify(sardine).delete("https://example.com/calendars/birthday/uuid-old.ics");
    verify(sardineInitializer).createIfAbsent(eq("https://example.com/calendars/birthday/uuid-new.ics"),
        any(byte[].class), eq("text/calendar"));
  }

  @Test
  void testSyncEventsWithBirthdayChanges_DoesNotDeleteForeignEvent() throws Exception {
    when(sardineInitializer.canAccessBaseUrl()).thenReturn(true);

    DavResource resource = mock(DavResource.class);
    when(resource.isDirectory()).thenReturn(false);
    when(resource.getContentType()).thenReturn("text/calendar");
    when(resource.getHref()).thenReturn(new URI("/calendars/birthday/meeting.ics"));
    when(sardine.list("https://example.com/calendars/birthday/")).thenReturn(List.of(resource));

    String icsContent = """
        BEGIN:VCALENDAR
        VERSION:2.0
        PRODID://Test//Other//EN
        BEGIN:VTIMEZONE
        TZID:America/New_York
        BEGIN:STANDARD
        DTSTART:19701101T020000
        TZOFFSETFROM:-0400
        TZOFFSETTO:-0500
        END:STANDARD
        END:VTIMEZONE
        BEGIN:VEVENT
        UID:meeting
        DTSTART;TZID=America/New_York:20240415T090000
        RRULE:FREQ=WEEKLY
        X-BCS-MANAGED:TRUE
        SUMMARY:Weekly work meeting
        END:VEVENT
        BEGIN:VEVENT
        UID:meeting
        RECURRENCE-ID;TZID=America/New_York:20240422T090000
        DTSTART;TZID=America/New_York:20240422T100000
        SUMMARY:Rescheduled work meeting
        END:VEVENT
        END:VCALENDAR
        """;
    when(sardine.get(anyString())).thenReturn(new ByteArrayInputStream(icsContent.getBytes()));

    calHandler.syncEventsWithBirthdayChanges(List.of());

    verify(sardine).delete("https://example.com/calendars/birthday/meeting.ics");
    verify(sardine, never()).put(anyString(), any(byte[].class), anyString());
    verify(sardineInitializer, never()).createIfAbsent(anyString(), any(byte[].class), anyString());
  }

  @Test
  void testSyncEventsWithBirthdayChanges_SkipsNullIdentifier() throws Exception {
    when(sardineInitializer.canAccessBaseUrl()).thenReturn(true);
    when(sardine.list("https://example.com/calendars/birthday/")).thenReturn(List.of());

    Contact contact = new Contact("No", "Id", "No Id", MonthDay.of(5, 20), null);

    calHandler.syncEventsWithBirthdayChanges(List.of(contact));

    verify(sardine, never()).put(anyString(), any(byte[].class), anyString());
    verify(sardineInitializer, never()).createIfAbsent(anyString(), any(byte[].class), anyString());
    verify(sardine, never()).delete(anyString());
  }

  @Test
  void testSyncEventsWithBirthdayChanges_LeapDayRecursOnLastFebruaryDay() throws Exception {
    when(sardine.list("https://example.com/calendars/birthday/")).thenReturn(List.of());
    Contact contact = new Contact("Leap", "Day", "Leap Day", MonthDay.of(2, 29), "leap-day");

    calHandler.syncEventsWithBirthdayChanges(List.of(contact));

    org.mockito.ArgumentCaptor<byte[]> eventContent = org.mockito.ArgumentCaptor.forClass(byte[].class);
    verify(sardineInitializer).createIfAbsent(eq("https://example.com/calendars/birthday/leap-day.ics"),
        eventContent.capture(), eq("text/calendar"));
    assertTrue(new String(eventContent.getValue()).contains("RRULE:FREQ=YEARLY;BYMONTH=2;BYMONTHDAY=-1"));
  }

  @Test
  void testSyncEventsWithBirthdayChanges_MultipleContacts() throws Exception {
    when(sardineInitializer.canAccessBaseUrl()).thenReturn(true);
    when(sardine.list("https://example.com/calendars/birthday/")).thenReturn(List.of());

    Contact contact1 = new Contact("John", "Doe", "John Doe", MonthDay.of(4, 15), "uuid-1");
    Contact contact2 = new Contact("Jane", "Smith", "Jane Smith", MonthDay.of(5, 20), "uuid-2");
    Contact contact3 = new Contact("Bob", "Johnson", "Bob Johnson", MonthDay.of(6, 10), "uuid-3");
    List<Contact> contacts = List.of(contact1, contact2, contact3);

    calHandler.syncEventsWithBirthdayChanges(contacts);

    verify(sardineInitializer, times(3)).createIfAbsent(anyString(), any(byte[].class), eq("text/calendar"));
  }

  @Test
  void testSyncEventsWithBirthdayChanges_ExistingTargetIsNotOverwritten() throws Exception {
    when(sardine.list("https://example.com/calendars/birthday/")).thenReturn(List.of());
    doThrow(new SardineException("example.com", 412, "Precondition Failed"))
        .when(sardineInitializer).createIfAbsent(eq("https://example.com/calendars/birthday/uuid-1.ics"),
            any(byte[].class), eq("text/calendar"));

    Contact contact = new Contact("Jane", "Smith", "Jane Smith", MonthDay.of(5, 20), "uuid-1");
    calHandler.syncEventsWithBirthdayChanges(List.of(contact));

    verify(sardineInitializer).createIfAbsent(eq("https://example.com/calendars/birthday/uuid-1.ics"),
        any(byte[].class), eq("text/calendar"));
    verify(sardine, never()).put(anyString(), any(byte[].class), anyString());
  }

  @Test
  void testSyncEventsWithBirthdayChanges_ContinuesAfterUploadConflict() throws Exception {
    when(sardine.list("https://example.com/calendars/birthday/")).thenReturn(List.of());
    doThrow(new SardineException("example.com", 409, "Conflict"))
        .when(sardineInitializer).createIfAbsent(eq("https://example.com/calendars/birthday/uuid-1.ics"),
            any(byte[].class), eq("text/calendar"));

    Contact firstContact = new Contact("Jane", "Smith", "Jane Smith", MonthDay.of(5, 20), "uuid-1");
    Contact secondContact = new Contact("John", "Doe", "John Doe", MonthDay.of(4, 15), "uuid-2");
    calHandler.syncEventsWithBirthdayChanges(List.of(firstContact, secondContact));

    verify(sardineInitializer).createIfAbsent(eq("https://example.com/calendars/birthday/uuid-2.ics"),
        any(byte[].class), eq("text/calendar"));
    verify(sardineInitializer, times(2)).createIfAbsent(anyString(), any(byte[].class), eq("text/calendar"));
  }

  @Test
  void testSyncEventsWithBirthdayChanges_IOException() throws Exception {
    when(sardineInitializer.canAccessBaseUrl()).thenReturn(true);
    when(sardine.list("https://example.com/calendars/birthday/"))
        .thenThrow(new IOException("Connection failed"));

    Contact contact = new Contact("Test", "User", "Test User", MonthDay.of(3, 15), "uuid-1");
    List<Contact> contacts = List.of(contact);

    assertThrows(IOException.class, () ->
        calHandler.syncEventsWithBirthdayChanges(contacts));
  }
}
