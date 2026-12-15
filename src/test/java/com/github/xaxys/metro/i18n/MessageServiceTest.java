package com.github.xaxys.metro.i18n;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.github.xaxys.metro.compat.PlayerLocaleChangeListener;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerLocaleChangeEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

class MessageServiceTest {

    private static final String SECTION_SIGN = "\u00A7";

    @Test
    void localeResolverNormalizesAndTracksPlayerLocaleEvents() {
        assertEquals("zh_cn", LocaleResolver.normalize("zh_CN"));
        assertEquals("en_us", LocaleResolver.normalize(" en-US "));
        assertEquals("fr", LocaleResolver.normalize("FR"));
        assertNull(LocaleResolver.normalize(null));
        assertNull(LocaleResolver.normalize(""));
        assertNull(LocaleResolver.normalize("invalid!locale"));

        LocaleResolver resolver = new LocaleResolver();
        UUID playerId = UUID.randomUUID();
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(playerId);
        when(player.getLocale()).thenReturn("en_US");

        assertEquals("en_us", resolver.localeOf(player));

        // PlayerLocaleChangeEvent overrides getLocale() because clients send settings after join.
        PlayerLocaleChangeListener localeListener = new PlayerLocaleChangeListener(resolver::remember);
        PlayerLocaleChangeEvent changeEvent = mock(PlayerLocaleChangeEvent.class);
        when(changeEvent.getPlayer()).thenReturn(player);
        when(changeEvent.getLocale()).thenReturn("zh_CN");
        localeListener.onPlayerLocaleChange(changeEvent);
        assertEquals("zh_cn", resolver.localeOf(player));

        // Quit clears the cache so subsequent lookup falls back to getLocale().
        PlayerQuitEvent quitEvent = mock(PlayerQuitEvent.class);
        when(quitEvent.getPlayer()).thenReturn(player);
        resolver.onQuit(quitEvent);
        assertEquals("en_us", resolver.localeOf(player));

        // Disabling client locale detection returns null so MessageService uses config default.
        resolver.setUseClientLocale(false);
        assertNull(resolver.localeOf(player));

        // Non-players (console) never report a client locale.
        resolver.setUseClientLocale(true);
        CommandSender console = mock(CommandSender.class);
        assertNull(resolver.localeOf(console));
    }

    @Test
    void fallbackChainFollowsExactLanguageDefaultEnUsOrder() {
        Map<String, Map<String, MessageTemplate>> data = new LinkedHashMap<String, Map<String, MessageTemplate>>();
        data.put("en_us", mapOf(
                "only-en", "EN",
                "in-def", "EN",
                "in-lang", "EN",
                "in-exact", "EN"));
        data.put("zh_cn", mapOf(
                "in-def", "ZH",
                "in-lang", "ZH",
                "in-exact", "ZH"));
        data.put("fr", mapOf(
                "in-lang", "FR",
                "in-exact", "FR"));
        data.put("fr_ca", mapOf(
                "in-exact", "FR_CA"));

        LocaleCatalog catalog = LocaleCatalog.of(data);
        assertEquals(Arrays.asList("fr_ca", "fr", "zh_cn", "en_us"), catalog.chain("fr_ca", "zh_cn"));
        assertEquals(Arrays.asList("fr", "zh_cn", "en_us"), catalog.chain("fr_be", "zh_cn"));
        assertEquals(Arrays.asList("zh_cn", "en_us"), catalog.chain("de_de", "zh_cn"));
        assertEquals(Arrays.asList("en_us", "zh_cn"), catalog.chain("en_gb", "zh_cn"));
        assertEquals(Arrays.asList("zh_cn", "en_us"), catalog.chain("zh_tw", "en_us"));

        List<String> logs = new ArrayList<String>();
        Logger logger = MessageCatalogIntegrityTest.capturingLogger("metro-chain-test", logs);
        MessageService service = new MessageService(catalog, "zh_cn", new LocaleResolver(), logger);

        assertEquals("FR_CA", service.format("fr_ca", "in-exact"));
        assertEquals("FR", service.format("fr_ca", "in-lang"));
        assertEquals("ZH", service.format("fr_ca", "in-def"));
        assertEquals("EN", service.format("fr_ca", "only-en"));
        assertEquals("FR_CA", service.format(Locale.CANADA_FRENCH, "in-exact"));
    }

    @Test
    void colorCodesAndArgumentsNeverInjectColorsIntoUserInput() {
        Map<String, Map<String, MessageTemplate>> data = new LinkedHashMap<String, Map<String, MessageTemplate>>();
        data.put("en_us", mapOf(
                "prefix", "&a[Metro]&r ",
                "greet", "&eHello &f%1$s&e #%2$d"));
        LocaleCatalog catalog = LocaleCatalog.of(data);
        List<String> logs = new ArrayList<String>();
        Logger logger = MessageCatalogIntegrityTest.capturingLogger("metro-color-test", logs);
        MessageService service = new MessageService(catalog, "en_us", new LocaleResolver(), logger);

        String formatted = service.format("en_us", "greet", "&4EvilName", 7);
        assertEquals(SECTION_SIGN + "eHello " + SECTION_SIGN + "f&4EvilName" + SECTION_SIGN + "e #7", formatted);

        CommandSender sender = mock(CommandSender.class);
        service.send(sender, "greet", "Alice", 2);
        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(sender).sendMessage(captor.capture());
        assertEquals(
                SECTION_SIGN + "a[Metro]" + SECTION_SIGN + "r "
                        + SECTION_SIGN + "eHello " + SECTION_SIGN + "fAlice" + SECTION_SIGN + "e #2",
                captor.getValue());
    }

    @Test
    void brokenTemplateFallsBackToEnUsAndLogsOnceUntilReload() {
        Map<String, Map<String, MessageTemplate>> data = new LinkedHashMap<String, Map<String, MessageTemplate>>();
        data.put("en_us", mapOf(
                "log.i18n.bad-template", "Bad template %1$s in %2$s (%3$s)",
                "greeting", "Station %1$s (%2$d)"));
        data.put("zh_cn", mapOf(
                "greeting", "Broken %1$d %9$s"));

        LocaleCatalog catalog = LocaleCatalog.of(data);
        List<String> logs = new ArrayList<String>();
        Logger logger = MessageCatalogIntegrityTest.capturingLogger("metro-broken-test", logs);
        MessageService service = new MessageService(catalog, "en_us", new LocaleResolver(), logger);

        // First render falls back to en_us and logs once.
        assertEquals("Station Central (3)", service.format("zh_cn", "greeting", "Central", 3));
        assertEquals(1, logs.size());
        assertTrue(logs.get(0).contains("greeting"));
        assertTrue(logs.get(0).contains("zh_cn"));

        // Second render still falls back without logging again.
        assertEquals("Station West (4)", service.format("zh_cn", "greeting", "West", 4));
        assertEquals(1, logs.size());

        // Reload clears log-once memory.
        service.update(catalog, "en_us");
        assertEquals("Station East (5)", service.format("zh_cn", "greeting", "East", 5));
        assertEquals(2, logs.size());
    }

    @Test
    void staleDiskTemplateWithExtraPlaceholdersFallsBackToSameLocaleJarDefault() {
        Map<String, Map<String, MessageTemplate>> disk = new LinkedHashMap<String, Map<String, MessageTemplate>>();
        disk.put("en_us", mapOf(
                "log.i18n.bad-template", "Bad %1$s %2$s %3$s",
                "fare.line", "Old EN %1$s %2$s %3$s %4$s"));
        disk.put("zh_cn", mapOf(
                "fare.line", "Old ZH %1$s %2$s %3$s %4$s"));

        Map<String, Map<String, MessageTemplate>> jar = new LinkedHashMap<String, Map<String, MessageTemplate>>();
        jar.put("en_us", mapOf("fare.line", "New EN %1$s %2$s %3$s"));
        jar.put("zh_cn", mapOf("fare.line", "New ZH %1$s %2$s %3$s"));

        LocaleCatalog catalog = LocaleCatalog.of(disk, jar);
        List<String> logs = new ArrayList<String>();
        Logger logger = MessageCatalogIntegrityTest.capturingLogger("metro-stale-disk-test", logs);
        MessageService service = new MessageService(catalog, "zh_cn", new LocaleResolver(), logger);

        // Stale zh_cn disk template with %4$s safely falls back to zh_cn JAR default (NOT raw %1$s!)
        assertEquals("New ZH Line1 5.0 default", service.format("zh_cn", "fare.line", "Line1", "5.0", "default"));
        // Stale en_us disk template safely falls back to en_us JAR default
        assertEquals("New EN Red 5.0 default", service.format("en_us", "fare.line", "Red", "5.0", "default"));
    }

    @Test
    void brokenEnUsTemplateNeverCrashesAndMissingKeyLogsOnce() {
        Map<String, Map<String, MessageTemplate>> data = new LinkedHashMap<String, Map<String, MessageTemplate>>();
        data.put("en_us", mapOf(
                "log.i18n.bad-template", "Bad %1$s %2$s %3$s",
                "log.i18n.missing-key", "Missing %1$s",
                "broken", "&c100% done %1$d"));

        LocaleCatalog catalog = LocaleCatalog.of(data);
        List<String> logs = new ArrayList<String>();
        Logger logger = MessageCatalogIntegrityTest.capturingLogger("metro-broken-en-test", logs);
        MessageService service = new MessageService(catalog, "en_us", new LocaleResolver(), logger);

        // Broken en_us template returns colorized raw template without throwing.
        assertEquals(SECTION_SIGN + "c100% done %1$d", service.format("en_us", "broken", "not-an-int"));
        assertEquals(1, logs.size());

        // Missing key returns key itself and logs once.
        assertEquals("no.such.key", service.format("en_us", "no.such.key"));
        assertEquals("no.such.key", service.format("en_us", "no.such.key"));
        assertEquals(2, logs.size());
    }

    @Test
    void multiLineListsEmptySilenceAndConsoleLoggingWork() {
        Map<String, Map<String, MessageTemplate>> data = new LinkedHashMap<String, Map<String, MessageTemplate>>();
        Map<String, MessageTemplate> en = new LinkedHashMap<String, MessageTemplate>();
        en.put("prefix", MessageTemplate.single("&a[M]&r "));
        en.put("silenced", MessageTemplate.single(""));
        en.put("help", MessageTemplate.list(Arrays.asList("&eLine 1 %1$s", "&7Line 2")));
        en.put("log.status", MessageTemplate.single("&aReady &f%1$d"));
        data.put("en_us", en);

        LocaleCatalog catalog = LocaleCatalog.of(data);
        List<String> logs = new ArrayList<String>();
        Logger logger = MessageCatalogIntegrityTest.capturingLogger("metro-lines-test", logs);
        MessageService service = new MessageService(catalog, "en_us", new LocaleResolver(), logger);

        // Empty template sends nothing and formatPrefixed returns empty string (never bare prefix).
        CommandSender silentReceiver = mock(CommandSender.class);
        service.send(silentReceiver, "silenced");
        verify(silentReceiver, never()).sendMessage(org.mockito.ArgumentMatchers.anyString());
        assertEquals("", service.formatPrefixed(silentReceiver, "silenced"));

        // lines() returns each formatted line.
        List<String> rendered = service.lines("en_us", "help", "ok");
        assertEquals(Arrays.asList(SECTION_SIGN + "eLine 1 ok", SECTION_SIGN + "7Line 2"), rendered);

        // sendLines() sends each line without prefix.
        CommandSender helpReceiver = mock(CommandSender.class);
        service.sendLines(helpReceiver, "help", "ok");
        verify(helpReceiver).sendMessage(SECTION_SIGN + "eLine 1 ok");
        verify(helpReceiver).sendMessage(SECTION_SIGN + "7Line 2");

        // log() uses default locale and strips colour codes.
        service.log(Level.INFO, "log.status", 42);
        assertEquals(1, logs.size());
        assertEquals("INFO:Ready 42", logs.get(0));
        assertFalse(logs.get(0).contains(SECTION_SIGN));
    }

    @Test
    void catalogLoaderCopiesDefaultsPreservesAdminEditsMergesMissingAndLoadsExtraLocales(@TempDir Path tempDir)
            throws Exception {
        File messagesDir = tempDir.resolve("messages").toFile();
        CatalogLoader loader = new CatalogLoader(
                messagesDir, path -> MessageServiceTest.class.getClassLoader().getResourceAsStream(path));

        // First load copies shipped en_us.yml and zh_cn.yml.
        List<LocalizedMessage> issues = new ArrayList<LocalizedMessage>();
        LocaleCatalog first = loader.load(issues);
        assertEquals(Collections.emptyList(), issues);
        assertTrue(new File(messagesDir, "en_us.yml").isFile());
        assertTrue(new File(messagesDir, "zh_cn.yml").isFile());
        assertTrue(first.hasLocale("en_us"));
        assertTrue(first.hasLocale("zh_cn"));

        // Admin edits en_us.yml with a partial file and adds a custom ja_jp.yml (with UTF-8 BOM).
        String partialEn = "prefix: '&b[Custom]&r '\ncommon:\n  no-permission: '&cNope'\n";
        Files.write(new File(messagesDir, "en_us.yml").toPath(), partialEn.getBytes(StandardCharsets.UTF_8));
        String customJa = "\uFEFFcommon:\n  no-permission: '&cCustomJA'\n";
        Files.write(new File(messagesDir, "ja_jp.yml").toPath(), customJa.getBytes(StandardCharsets.UTF_8));

        List<LocalizedMessage> secondIssues = new ArrayList<LocalizedMessage>();
        LocaleCatalog second = loader.load(secondIssues);

        // Admin's file on disk was NOT overwritten.
        String diskContent = new String(
                Files.readAllBytes(new File(messagesDir, "en_us.yml").toPath()), StandardCharsets.UTF_8);
        assertEquals(partialEn, diskContent);

        // Admin override took effect, missing keys merged from jar defaults, ja_jp loaded.
        assertEquals("&b[Custom]&r ", second.get("en_us", "prefix").text());
        assertEquals("&cNope", second.get("en_us", "common.no-permission").text());
        assertTrue(second.get("en_us", "common.player-only") != null);
        assertTrue(second.hasLocale("ja_jp"));
        assertEquals("&cCustomJA", second.get("ja_jp", "common.no-permission").text());
        assertTrue(secondIssues.stream().anyMatch(m -> "log.i18n.merged-defaults".equals(m.key())));
    }

    @Test
    void catalogLoaderFallsBackToJarDefaultsWhenDiskFileIsCorrupt(@TempDir Path tempDir) throws Exception {
        File messagesDir = tempDir.resolve("messages").toFile();
        assertTrue(messagesDir.mkdirs());
        Files.write(
                new File(messagesDir, "zh_cn.yml").toPath(),
                "broken: [unterminated\n".getBytes(StandardCharsets.UTF_8));

        CatalogLoader loader = new CatalogLoader(
                messagesDir, path -> MessageServiceTest.class.getClassLoader().getResourceAsStream(path));
        List<LocalizedMessage> issues = new ArrayList<LocalizedMessage>();
        LocaleCatalog catalog = loader.load(issues);

        assertTrue(catalog.hasLocale("zh_cn"));
        assertTrue(catalog.get("zh_cn", "prefix") != null);
        assertTrue(issues.stream().anyMatch(m -> "log.i18n.file-invalid".equals(m.key())));
    }

    @Test
    void shippedLocalesHonorPlayerLocaleChangeAndReorderedPositionalArgs() {
        CatalogLoader loader = new CatalogLoader(
                new File("unused"), path -> MessageServiceTest.class.getClassLoader().getResourceAsStream(path));
        LocaleCatalog catalog = LocaleCatalog.of(loader.loadJarDefaults(new ArrayList<LocalizedMessage>()));
        LocaleResolver resolver = new LocaleResolver();
        List<String> logs = new ArrayList<String>();
        Logger logger = MessageCatalogIntegrityTest.capturingLogger("metro-player-e2e-test", logs);
        MessageService service = new MessageService(catalog, "en_us", resolver, logger);

        UUID id = UUID.randomUUID();
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(id);
        when(player.getLocale()).thenReturn("en_US");

        String enMsg = service.format(player, "common.station-not-found", "Central", "Line1");
        assertTrue(enMsg.contains("Central") && enMsg.contains("Line1"));
        assertTrue(enMsg.indexOf("Central") < enMsg.indexOf("Line1"));

        PlayerLocaleChangeListener localeListener = new PlayerLocaleChangeListener(resolver::remember);
        PlayerLocaleChangeEvent change = mock(PlayerLocaleChangeEvent.class);
        when(change.getPlayer()).thenReturn(player);
        when(change.getLocale()).thenReturn("zh_CN");
        localeListener.onPlayerLocaleChange(change);

        String zhMsg = service.format(player, "common.station-not-found", "Central", "Line1");
        assertTrue(zhMsg.contains("Central") && zhMsg.contains("Line1"));
        // zh_cn puts line (%2$s) before station (%1$s).
        assertTrue(zhMsg.indexOf("Line1") < zhMsg.indexOf("Central"));
        assertEquals(Collections.emptyList(), logs);
    }

    @Test
    void chainCacheRemainsBoundedUnderArbitraryClientLocales() {
        Map<String, Map<String, MessageTemplate>> data = new LinkedHashMap<String, Map<String, MessageTemplate>>();
        data.put("en_us", mapOf("k", "EN"));
        data.put("zh_cn", mapOf("k", "ZH"));
        LocaleCatalog catalog = LocaleCatalog.of(data);

        for (int i = 0; i < 500; i++) {
            String fakeLocale = String.format(Locale.ROOT, "aa_%06d", i);
            assertEquals(Arrays.asList("zh_cn", "en_us"), catalog.chain(fakeLocale, "zh_cn"));
            String fakeZhVariant = String.format(Locale.ROOT, "zh_%06d", i);
            assertEquals(Arrays.asList("zh_cn", "en_us"), catalog.chain(fakeZhVariant, "en_us"));
        }
        assertTrue(catalog.chainCacheSize() <= 4,
                "Expected collapsed bounded chainCache, got size: " + catalog.chainCacheSize());
    }

    private static Map<String, MessageTemplate> mapOf(String... pairs) {
        Map<String, MessageTemplate> map = new LinkedHashMap<String, MessageTemplate>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put(pairs[i], MessageTemplate.single(pairs[i + 1]));
        }
        return map;
    }
}
