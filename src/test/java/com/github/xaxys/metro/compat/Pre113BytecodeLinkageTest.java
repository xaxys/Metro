package com.github.xaxys.metro.compat;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Bytecode constant-pool linkage verification confirming that NO core class loaded on MC 1.11.2
 * or 1.12.x directly links {@code org.bukkit.block.data.*}, {@code PlayerLocaleChangeEvent},
 * {@code Material.RAIL}/{@code IRON_BARS}/{@code GLASS_PANE}, {@code Material#isItem()}, or
 * {@code Player#getLocale()}.
 *
 * <p>Only the explicitly isolated, capability-probed adapter classes ({@code ModernBlockAccess}
 * and {@code PlayerLocaleChangeListener}) may reference those post-1.11/1.12 symbols.</p>
 */
class Pre113BytecodeLinkageTest {

    private static final Set<String> ISOLATED_MODERN_ADAPTERS = Collections.unmodifiableSet(
            new HashSet<String>(Arrays.asList(
                    "com/github/xaxys/metro/compat/ModernBlockAccess",
                    "com/github/xaxys/metro/compat/PlayerLocaleChangeListener",
                    "com/github/xaxys/metro/ui/v1_21_6_spigot/SpigotDialogBackend")));

    private static final Set<String> REQUIRED_CORE_CLASSES = Collections.unmodifiableSet(
            new HashSet<String>(Arrays.asList(
                    "com/github/xaxys/metro/MetroPlugin",
                    "com/github/xaxys/metro/model/Direction",
                    "com/github/xaxys/metro/compat/BlockAccess",
                    "com/github/xaxys/metro/compat/BlockCompat",
                    "com/github/xaxys/metro/compat/CompatLayer",
                    "com/github/xaxys/metro/compat/LocaleCompat",
                    "com/github/xaxys/metro/compat/SoundCompat",
                    "com/github/xaxys/metro/runtime/ActiveTrip",
                    "com/github/xaxys/metro/runtime/CartPhysics",
                    "com/github/xaxys/metro/runtime/CartService",
                    "com/github/xaxys/metro/listener/WorldListener",
                    "com/github/xaxys/metro/i18n/LocaleResolver",
                    "com/github/xaxys/metro/fare/FareService",
                    "com/github/xaxys/metro/config/GuiConfig",
                    "com/github/xaxys/metro/config/PsdConfig",
                    "com/github/xaxys/metro/psd/DoorMaterialMatcher",
                    "com/github/xaxys/metro/psd/SignalService",
                    "com/github/xaxys/metro/psd/ScreenDoor",
                    "com/github/xaxys/metro/psd/PsdManager",
                    "com/github/xaxys/metro/service/SignRenderer",
                    "com/github/xaxys/metro/ui/MetroGuiBackend",
                    "com/github/xaxys/metro/ui/MetroPanelController",
                    "com/github/xaxys/metro/ui/chest/ChestGuiBackend",
                    "com/github/xaxys/metro/ui/chest/MetroInventoryHolder",
                    "com/github/xaxys/metro/ui/dialog/DialogSessionStore",
                    "com/github/xaxys/metro/ui/dialog/PaperDialogBackend",
                    "com/github/xaxys/metro/integration/coreprotect/CoreProtectHook",
                    "com/github/xaxys/metro/integration/protection/GriefPreventionHook",
                    "com/github/xaxys/metro/integration/protection/TownyHook")));

    private static final Set<String> FORBIDDEN_1_13_MATERIAL_FIELDS = Collections.unmodifiableSet(
            new HashSet<String>(Arrays.asList(
                    "RAIL",
                    "IRON_BARS",
                    "GLASS_PANE",
                    "TINTED_GLASS",
                    "OAK_SIGN",
                    "OAK_WALL_SIGN",
                    "LIME_WOOL",
                    "ORANGE_WOOL",
                    "RED_WOOL",
                    "GRAY_STAINED_GLASS_PANE",
                    "PLAYER_HEAD")));

    @Test
    void coreClassesContainZeroDirect1_13Or1_12OnlyBytecodeReferences() throws IOException {
        Path classesDir = resolveMainClassesDir();
        assertTrue(Files.isDirectory(classesDir), "Expected compiled main classes at " + classesDir.toAbsolutePath());

        Set<String> seenClasses = new HashSet<String>();
        List<String> violations = new ArrayList<String>();

        try (Stream<Path> walk = Files.walk(classesDir)) {
            List<Path> classFiles = new ArrayList<Path>();
            walk.filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".class"))
                    .sorted()
                    .forEach(classFiles::add);

            for (Path classFile : classFiles) {
                String rel = classesDir.relativize(classFile).toString().replace('\\', '/');
                String internalName = rel.substring(0, rel.length() - ".class".length());
                seenClasses.add(internalName);
                if (isIsolatedModernAdapter(internalName)) {
                    continue;
                }
                byte[] bytecode = Files.readAllBytes(classFile);
                inspectClassFile(internalName, bytecode, violations);
            }
        }

        for (String required : REQUIRED_CORE_CLASSES) {
            assertTrue(seenClasses.contains(required), "Required core class missing from scan: " + required);
        }
        assertTrue(violations.isEmpty(),
                "Pre-1.13 bytecode linkage violations found:\n  " + String.join("\n  ", violations));
    }

    private static boolean isIsolatedModernAdapter(String internalName) {
        for (String prefix : ISOLATED_MODERN_ADAPTERS) {
            if (internalName.equals(prefix) || internalName.startsWith(prefix + "$")) {
                return true;
            }
        }
        return false;
    }

    private static Path resolveMainClassesDir() {
        String prop = System.getProperty("metro.mainClassesDir");
        if (prop != null && !prop.trim().isEmpty()) {
            return Paths.get(prop);
        }
        return Paths.get("build", "classes", "java", "main");
    }

    /**
     * Parses JVM ClassFile constant pool (JVMS 4.4) to verify class, field, method, and descriptor
     * references without external bytecode libraries.
     */
    private static void inspectClassFile(String ownerClass, byte[] bytes, List<String> violations) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
        int magic = in.readInt();
        if (magic != 0xCAFEBABE) {
            violations.add(ownerClass + ": invalid class magic");
            return;
        }
        in.readUnsignedShort(); // minor
        int major = in.readUnsignedShort();
        if (major > 52) {
            violations.add(ownerClass + ": bytecode major " + major + " > 52 (Java 8)");
        }

        int cpCount = in.readUnsignedShort();
        int[] tags = new int[cpCount];
        String[] utf8 = new String[cpCount];
        int[] refA = new int[cpCount];
        int[] refB = new int[cpCount];

        for (int i = 1; i < cpCount; i++) {
            int tag = in.readUnsignedByte();
            tags[i] = tag;
            switch (tag) {
                case 1: // CONSTANT_Utf8
                    utf8[i] = in.readUTF();
                    break;
                case 3: // Integer
                case 4: // Float
                    in.readInt();
                    break;
                case 5: // Long
                case 6: // Double
                    in.readLong();
                    i++; // takes 2 slots
                    break;
                case 7: // Class
                case 8: // String
                case 16: // MethodType
                case 19: // Module
                case 20: // Package
                    refA[i] = in.readUnsignedShort();
                    break;
                case 9:  // Fieldref
                case 10: // Methodref
                case 11: // InterfaceMethodref
                case 12: // NameAndType
                case 17: // Dynamic
                case 18: // InvokeDynamic
                    refA[i] = in.readUnsignedShort();
                    refB[i] = in.readUnsignedShort();
                    break;
                case 15: // MethodHandle
                    in.readUnsignedByte();
                    in.readUnsignedShort();
                    break;
                default:
                    throw new IOException("Unknown constant pool tag " + tag + " in " + ownerClass);
            }
        }

        for (int i = 1; i < cpCount; i++) {
            int tag = tags[i];
            if (tag == 7) { // CONSTANT_Class
                String cls = utf8[refA[i]];
                if (cls != null) {
                    if (cls.startsWith("org/bukkit/block/data/") || cls.contains("Lorg/bukkit/block/data/")) {
                        violations.add(ownerClass + " links forbidden class " + cls);
                    }
                    if (cls.equals("org/bukkit/event/player/PlayerLocaleChangeEvent")
                            || cls.contains("Lorg/bukkit/event/player/PlayerLocaleChangeEvent;")) {
                        violations.add(ownerClass + " links forbidden class " + cls);
                    }
                    if (cls.startsWith("net/md_5/bungee/api/dialog/")
                            || cls.contains("Lnet/md_5/bungee/api/dialog/")
                            || cls.startsWith("io/papermc/paper/dialog/")
                            || cls.contains("Lio/papermc/paper/dialog/")
                            || cls.equals("org/bukkit/event/player/PlayerCustomClickEvent")
                            || cls.equals("io/papermc/paper/event/player/PlayerCustomClickEvent")) {
                        violations.add(ownerClass + " links forbidden dialog class " + cls);
                    }
                }
            } else if (tag == 12) { // CONSTANT_NameAndType (method/field descriptors)
                String desc = utf8[refB[i]];
                if (desc != null) {
                    if (desc.contains("Lorg/bukkit/block/data/")) {
                        violations.add(ownerClass + " has forbidden descriptor " + desc);
                    }
                    if (desc.contains("Lorg/bukkit/event/player/PlayerLocaleChangeEvent;")) {
                        violations.add(ownerClass + " has forbidden descriptor " + desc);
                    }
                    if (desc.contains("Lnet/md_5/bungee/api/dialog/")
                            || desc.contains("Lio/papermc/paper/dialog/")
                            || desc.contains("Lorg/bukkit/event/player/PlayerCustomClickEvent;")
                            || desc.contains("Lio/papermc/paper/event/player/PlayerCustomClickEvent;")) {
                        violations.add(ownerClass + " has forbidden dialog descriptor " + desc);
                    }
                }
            } else if (tag == 9) { // CONSTANT_Fieldref
                String targetClass = utf8[refA[refA[i]]];
                String fieldName = utf8[refA[refB[i]]];
                if ("org/bukkit/Material".equals(targetClass) && fieldName != null) {
                    if (FORBIDDEN_1_13_MATERIAL_FIELDS.contains(fieldName) || fieldName.startsWith("LEGACY_")) {
                        violations.add(ownerClass + " directly links Material." + fieldName);
                    }
                }
            } else if (tag == 10 || tag == 11) { // Methodref / InterfaceMethodref
                String targetClass = utf8[refA[refA[i]]];
                String methodName = utf8[refA[refB[i]]];
                String methodDesc = utf8[refB[refB[i]]];
                if ("org/bukkit/Material".equals(targetClass)
                        && "isItem".equals(methodName)
                        && "()Z".equals(methodDesc)) {
                    violations.add(ownerClass + " directly invokes Material#isItem()");
                }
                if ("org/bukkit/entity/Player".equals(targetClass)
                        && "getLocale".equals(methodName)
                        && "()Ljava/lang/String;".equals(methodDesc)) {
                    violations.add(ownerClass + " directly invokes Player#getLocale()");
                }
            }
        }
    }
}
