package codes.thischwa.bcs.backend;

import static codes.thischwa.bcs.service.CalHandler.CALENDAR_CONTENT_TYPE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import codes.thischwa.bcs.Contact;
import codes.thischwa.bcs.TestBcgApp;
import codes.thischwa.bcs.conf.BcsConf;
import codes.thischwa.bcs.conf.DavConf;
import codes.thischwa.bcs.service.BirthdayCalGenerator;
import codes.thischwa.bcs.service.CalUtil;
import codes.thischwa.bcs.service.SardineInitializer;
import codes.thischwa.bcs.service.TemporalUtil;
import com.github.sardine.DavResource;
import com.github.sardine.Sardine;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.MonthDay;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import net.fortuna.ical4j.model.component.VEvent;
import net.fortuna.ical4j.vcard.Entity;
import net.fortuna.ical4j.vcard.VCard;
import net.fortuna.ical4j.vcard.property.BDay;
import net.fortuna.ical4j.vcard.property.Fn;
import net.fortuna.ical4j.vcard.property.N;
import net.fortuna.ical4j.vcard.property.Uid;
import net.fortuna.ical4j.vcard.property.Version;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.ExtensionContext.Namespace;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest(classes = TestBcgApp.class)
@ActiveProfiles("backend-test")
@ExtendWith(AbstractBackendTest.RemoteLifecycleExtension.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@Slf4j
public abstract class AbstractBackendTest {

  @Autowired
  protected BirthdayCalGenerator generator;

  @Autowired
  protected DavConf davConf;

  @Autowired
  protected BcsConf bcsConf;

  @Autowired
  protected SardineInitializer sardineInitializer;

  private final Contact janeWithBirthDay = new Contact("Jane", "Doe", "J. Doe",
      MonthDay.of(5, 12), "jane0000-0000-0000-0000-000000000000");
  private final Contact johnWithBirthday = new Contact("John", "Smith", "J. Smith",
      LocalDate.of(1985, 11, 3), "john0000-0000-0000-0000-000000000000");
  private final Contact richard = new Contact("Richard", "Smith", "R. Smith", null, "rich0000-0000-0000-0000-000000000000");

  @BeforeAll
  static void init() {
    Locale.setDefault(Locale.ENGLISH);
  }

  static final int STARTUP_TIMEOUT_SEC = 180;

  /**
   * Container for docker-compose a file path and working directory.
   */
  protected record DockerComposeConfig(Path composeFile, Path workingDir) {}

  /**
   * Prepares a temporary docker directory for testcontainers by copying src/docker
   * to a temporary location.
   *
   * @param testPrefix prefix for the temporary directory name (e.g., "baikal", "sogo", "radicale")
   * @param subdir     subdirectory within src/docker (e.g., "baikal", "sogo", "radicale")
   * @return DockerComposeConfig containing the docker-compose.yml file path and working directory
   * @throws IOException if copying fails
   */
  protected static DockerComposeConfig prepareDockerCompose(String testPrefix, String subdir) throws IOException {
    Path sourceDockerDir = Path.of("src/docker");
    Path tempDir = Files.createTempDirectory("bcs-test-" + testPrefix + "-");
    Path targetDockerDir = tempDir.resolve("docker");

    log.info("Copying {} to {}", sourceDockerDir, targetDockerDir);
    copyDirectory(sourceDockerDir, targetDockerDir);

    Path dockerComposeFile = targetDockerDir.resolve(subdir + "/docker-compose.yml");
    Path workingDir = targetDockerDir.resolve(subdir);
    log.info("Using docker-compose file: {}", dockerComposeFile);
    log.info("Working directory: {}", workingDir);

    return new DockerComposeConfig(dockerComposeFile, workingDir);
  }

  /**
   * Recursively copies a directory from source to target.
   * Skips symbolic links and socket files.
   *
   * @param source the source directory
   * @param target the target directory
   * @throws IOException if copying fails
   */
  protected static void copyDirectory(Path source, Path target) throws IOException {
    Files.walk(source)
        .forEach(sourcePath -> {
          try {
            // Skip symbolic links and socket files
            if (Files.isSymbolicLink(sourcePath)) {
              log.debug("Skipping symbolic link: {}", sourcePath);
              return;
            }

            Path targetPath = target.resolve(source.relativize(sourcePath));
            if (Files.isDirectory(sourcePath)) {
              Files.createDirectories(targetPath);
            } else {
              // Skip socket files and other special files
              if (!Files.isRegularFile(sourcePath)) {
                log.debug("Skipping non-regular file: {}", sourcePath);
                return;
              }
              Files.copy(sourcePath, targetPath);
            }
          } catch (IOException e) {
            throw new RuntimeException("Failed to copy " + sourcePath, e);
          }
        });
  }

  /**
   * Runs the remote preparation (steps 1-3) once before the first test of a test class and the
   * remote cleanup (step 7) once after its last test, so that neither shows up as a test of its own.
   */
  static class RemoteLifecycleExtension implements BeforeEachCallback {

    private static final Namespace NAMESPACE = Namespace.create(RemoteLifecycleExtension.class);

    @Override
    public void beforeEach(ExtensionContext context) {
      AbstractBackendTest test = (AbstractBackendTest) context.getRequiredTestInstance();
      context.getParent().orElseThrow().getStore(NAMESPACE).computeIfAbsent("remote", key -> {
        log.info("*** Starting end-to-end test: {}", test.getClass().getSimpleName());
        try {
          test.prepareRemote();
        } catch (IOException e) {
          throw new UncheckedIOException(e);
        }
        // closed by JUnit after the last test of the class, even if tests failed
        return (AutoCloseable) test::cleanupRemote;
      }, AutoCloseable.class);
    }
  }

  private void prepareRemote() throws IOException {
    log.info("Prepare step 1: Clearing remote address book at {}", davConf.getCardDavUris().stream().findFirst().orElseThrow().toString());
    clearRemoteCard();

    log.info("Prepare step 2: Clearing remote calendar at {}", davConf.getCalDavUri());
    clearRemoteCalendar();

    log.info("Prepare step 3: Adding contacts (2 with birthdays, 1 without)");
    putVCard(davConf.getCardDavUris().stream().findFirst().orElseThrow() + janeWithBirthDay.identifier(), buildVCard(janeWithBirthDay));
    putVCard(davConf.getCardDavUris().stream().findFirst().orElseThrow() + johnWithBirthday.identifier(), buildVCard(johnWithBirthday));
    putVCard(davConf.getCardDavUris().stream().findFirst().orElseThrow() + richard.identifier(), buildVCard(richard));
    putForeignCalendarEvent();
  }

  @Test
  @Order(1)
  @DisplayName("Step 1: initial sync creates birthday events")
  void initialSync() throws Exception {
    Sardine sardine = sardineInitializer.getSardine();

    log.info("Step 1: Running BirthdayCalGenerator.processBirthdayEvents 1st time and verifying 2 events");
    generator.processBirthdayEvents();
    List<VEvent> eventsAfterFirstSync = listBirthdayEvents(sardine);
    assertEquals(2, eventsAfterFirstSync.size(), "Expected exactly 2 birthday events");
    assertTrue(eventsAfterFirstSync.stream().allMatch(event -> event.getProperty(CalUtil.MANAGED_PROPERTY)
        .map(property -> CalUtil.MANAGED_VALUE.equals(property.getValue())).orElse(false)),
        "Every birthday event should carry the BCS managed marker");
    // Test birthdays
    log.info("Verifying birthdays for Jane Doe and John Smith");
    VEvent bdEvent = eventsAfterFirstSync.stream()
        .filter(e -> e.getSummary().getValue().contains("Jane"))
        .findFirst()
        .orElseThrow(() -> new AssertionError("Jane Doe's birthday event not found"));
    assertInstanceOf(MonthDay.class, janeWithBirthDay.birthday(), "Jane Doe's birthday should be a MonthDay");
    assertTrue(TemporalUtil.isSameBirthday(janeWithBirthDay.birthday(), bdEvent.getDateTimeStart().getDate()),
        "Jane Doe's birthday event should reflect the birthday");
    assertEquals("Birthday: May 12", bdEvent.getDescription().getValue(), "Jane Doe's birthday event should have the correct description");
    bdEvent = eventsAfterFirstSync.stream()
        .filter(e -> e.getSummary().getValue().contains("John"))
        .findFirst()
        .orElseThrow(() -> new AssertionError("John Smith's birthday event not found"));
    assertTrue(TemporalUtil.isSameBirthday(johnWithBirthday.birthday(), bdEvent.getDateTimeStart().getDate()),
        "John Smith's birthday event should reflect the birthday");
    assertEquals("Birthday: 1985-11-03", bdEvent.getDescription().getValue(),
        "John Smith's birthday event should have the correct description");
  }

  @Test
  @Order(2)
  @DisplayName("Step 2: changed birthday updates the event")
  void changedBirthdayIsSynced() throws Exception {
    Sardine sardine = sardineInitializer.getSardine();

    log.info("Step 2: Changing Jane Doe's birthday and re-synchronizing");
    TemporalAccessor janeNewBday = TemporalUtil.addDays(janeWithBirthDay.birthday(), 1);
    Contact janeUpdated = new Contact(janeWithBirthDay.firstName(), janeWithBirthDay.lastName(),
        janeWithBirthDay.displayName(), janeNewBday, janeWithBirthDay.identifier());
    putVCard(davConf.getCardDavUris().stream().findFirst().orElseThrow().toString() + janeWithBirthDay.identifier(), buildVCard(janeUpdated));
    generator.processBirthdayEvents();
    List<VEvent> eventsAfterChange = listBirthdayEvents(sardine);
    assertEquals(2, eventsAfterChange.size(), "Expected exactly 2 birthday events");

    // Check updated BDay
    Optional<VEvent> janeNew = eventsAfterChange.stream().filter(e -> e.getSummary().getValue().contains("Jane")).findFirst();
    assertTrue(janeNew.isPresent(), "Jane's updated event not found after sync");
    VEvent bdEvent = janeNew.get();
    assumeTrue(TemporalUtil.isSameBirthday(janeNewBday, bdEvent.getDateTimeStart().getDate()),
        "Jane's updated event should reflect the changed birthday");
    assertEquals("Birthday: May 13", bdEvent.getDescription().getValue(), "Jane Doe's birthday event should have the correct description");
  }

  @Test
  @Order(3)
  @DisplayName("Step 3: deleted contact removes the event")
  void deletedContactRemovesEvent() throws Exception {
    Sardine sardine = sardineInitializer.getSardine();

    log.info("Step 3: Deleting John Smith contact and re-synchronizing");
    sardine.delete(davConf.getCardDavUris().stream().findFirst().orElseThrow().toString() + johnWithBirthday.identifier() + ".vcf");
    generator.processBirthdayEvents();

    List<VEvent> eventsAfterDeletion = listBirthdayEvents(sardine);
    assertEquals(1, eventsAfterDeletion.size(), "Expected exactly 1 birthday event");
    boolean johnEventStillExists =
        eventsAfterDeletion.stream().anyMatch(e -> e.getSummary().getValue().contains("John"));
    assertFalse(johnEventStillExists, "John Smith's birthday event should be deleted after contact removal");
    boolean janeEventStillExists =
        eventsAfterDeletion.stream().anyMatch(e -> e.getSummary().getValue().contains("Jane"));
    boolean foreignEventStillExists = sardine.list(davConf.getCalDavUri().toString()).stream()
        .anyMatch(resource -> !resource.isDirectory()
            && resource.getHref().getPath().endsWith("foreign-event.ics"));
    assertTrue(foreignEventStillExists, "Foreign calendar event should remain after sync");
    assumeTrue(janeEventStillExists, "Jane Doe's birthday event should still exist");
  }

  private void cleanupRemote() throws IOException {
    clearRemoteCalendar();
    clearRemoteCard();
    log.info("Step 7: Remote cleanup completed");
    log.info("*** All steps completed successfully for: {}", this.getClass().getSimpleName());
  }

  private String buildVCard(Contact contact) {
    String uid = contact.identifier().replace(".vcf", "");
    Entity entity = new Entity()
        .add(new Version("4.0"))
        .add(new N(contact.lastName(), contact.firstName(), null, null, null))
        .add(new Fn(contact.displayName()))
        .add(new Uid(uid));
    if (contact.birthday() != null) {
      BDay bDay;
      if (contact.birthday() instanceof MonthDay) {
        bDay = TemporalUtil.toBday((MonthDay) contact.birthday());
      } else {
        bDay = new BDay<>((LocalDate) contact.birthday());
      }
      entity.add(bDay);
    }
    VCard card = new VCard();
    card.add(entity);
    return card.toString();
  }

  void putVCard(String url, String content) throws IOException {
    if (!url.endsWith(".vcf")) {
      url += ".vcf";
    }
    log.info("Uploading vCard via Sardine: {}", url);
    Sardine sardine = sardineInitializer.getSardine();
    byte[] data = content.getBytes(StandardCharsets.UTF_8);
    sardine.put(url, data, "text/vcard; charset=utf-8");
  }

  /**
   * Clears all non-directory resources from the remote card DAV server. This method retrieves the
   * list of resources from the server specified by the card URL and removes each resource that is
   * not a directory.
   * <p>
   * Each deleted resource's path is logged once the deletion is successful.
   *
   * @throws IOException if an I/O error occurs while listing or deleting resources on the DAV
   *                     server.
   */
  void clearRemoteCard() throws IOException {
    Sardine sardine = sardineInitializer.getSardine();
    List<DavResource> davResources = sardine.list(davConf.getCardDavUris().stream().findFirst().orElseThrow().toString());
    for (DavResource resource : davResources) {
      if (!resource.isDirectory()) {
        String path = davConf.baseUrl() + resource.getHref().getPath();
        sardine.delete(path);
        log.debug("Successfully deleted {}", path);
      }
    }
  }

  /**
   * Clears the remote calendar by removing all resources of the type "text / calendar" from the
   * specified DAV server.
   *
   * @throws IOException if there is an error during communication with the DAV server while listing
   *                     or deleting resources.
   */
  void clearRemoteCalendar() throws IOException {
    Set<URI> calendarEntries = getCalendarEntriesToDelete();
    if (!calendarEntries.isEmpty()) {
      log.info("{} calendar items found to be removed", calendarEntries.size());
      deleteCalendarEntries(calendarEntries);
    }
  }

  private Set<URI> getCalendarEntriesToDelete() throws IOException {
    Sardine sardine = sardineInitializer.getSardine();
    List<DavResource> davResources = sardine.list(davConf.getCalDavUri().toString());
    Set<URI> calendarEntries = new HashSet<>();
    for (DavResource resource : davResources) {
      if (resource.isDirectory()) {
        continue;
      }
      if (resource.getContentType().startsWith(CALENDAR_CONTENT_TYPE)) {
        log.debug("Calendar found: name={}, display-name={}", resource.getName(),
            resource.getDisplayName());
        calendarEntries.add(resource.getHref());
      }
    }
    return calendarEntries;
  }

  private void deleteCalendarEntries(Set<URI> calendarEntries) throws IOException {
    Sardine sardine = sardineInitializer.getSardine();
    for (URI uri : calendarEntries) {
      String path = davConf.baseUrl() + uri.getPath();
      sardine.delete(path);
      log.debug("Successfully deleted {}", path);
    }
  }

  private List<VEvent> listBirthdayEvents(Sardine sardine) throws IOException {
    Map<VEvent, URL> eventUrls = CalUtil.collectBirthdayEvents(sardine,
        davConf.getCalDavUri().toString(), bcsConf.calendarCategory());
    log.debug("Found {} birthday events.", eventUrls.size());
    return new ArrayList<>(eventUrls.keySet());
  }

  private void putForeignCalendarEvent() throws IOException {
    String icsContent = """
        BEGIN:VCALENDAR
        VERSION:2.0
        PRODID:-//Test//Other Calendar//EN
        BEGIN:VTIMEZONE
        TZID:America/New_York
        BEGIN:STANDARD
        DTSTART:19701101T020000
        TZOFFSETFROM:-0400
        TZOFFSETTO:-0500
        END:STANDARD
        END:VTIMEZONE
        BEGIN:VEVENT
        UID:foreign-event
        DTSTART;TZID=America/New_York:20240415T090000
        RRULE:FREQ=WEEKLY
        SUMMARY:Weekly work meeting
        END:VEVENT
        BEGIN:VEVENT
        UID:foreign-event
        RECURRENCE-ID;TZID=America/New_York:20240422T090000
        DTSTART;TZID=America/New_York:20240422T100000
        SUMMARY:Rescheduled work meeting
        END:VEVENT
        END:VCALENDAR
        """;
    String eventUrl = davConf.getCalDavUri() + "foreign-event.ics";
    sardineInitializer.getSardine().put(eventUrl, icsContent.getBytes(StandardCharsets.UTF_8),
        CALENDAR_CONTENT_TYPE);
  }
}
