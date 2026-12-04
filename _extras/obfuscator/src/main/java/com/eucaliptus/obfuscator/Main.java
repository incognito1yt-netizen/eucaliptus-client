package com.eucaliptus.obfuscator;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;

import java.io.BufferedOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Deque;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Eucaliptus build-time obfuscator.
 *
 * <p>Runs on the named (Yarn) jar produced by the Gradle {@code jar} task, right
 * before {@code remapJar}. It does three things:</p>
 *
 * <ol>
 *   <li><b>Name obfuscation.</b> Class names and selected member names are renamed,
 *       with the package preserved so {@code StreamProofEngine}'s
 *       {@code startsWith("com.eucaliptus.")} keeps working. Every reference is
 *       rewritten consistently by {@link ClassRemapper}, including class names that
 *       appear as string literals (payload-resolved modules, JVMTI specs).</li>
 *   <li><b>String concealing.</b> Every {@code LDC String} in a method body becomes
 *       {@code decrypt(LDC <base64>)} and the decryptor class is injected at
 *       {@code com/eucaliptus/client/runtime/ObfStrings}.</li>
 *   <li><b>Metadata scrubbing.</b> {@code SourceFile}, {@code SourceDebugExtension},
 *       the local variable table and {@code MethodParameters} are dropped, so a
 *       decompiler sees {@code var1} instead of {@code reachDistance} and no
 *       original file name. Line numbers stay for crash reports.</li>
 * </ol>
 *
 * <p><b>Name scopes.</b></p>
 * <ul>
 *   <li><b>Free packages</b> ({@code bot}, {@code command}, {@code config},
 *       {@code gui}, {@code hud}, {@code keybind}, {@code render}, {@code rotation},
 *       {@code util}): class names plus all members that cannot participate in an
 *       external override.</li>
 *   <li><b>{@code license/**}</b>: class names only. The package path is part of the
 *       integrity resource name and {@link com.google.gson.Gson} binds
 *       {@code LicenseConfig} fields, so member names stay.</li>
 *   <li><b>{@code module/**} and {@code ai/**}</b>: class names, using a stable
 *       content-derived name so the independently generated payload can follow the
 *       rename; plus {@code private} fields/methods and {@code static} methods.</li>
 *   <li><b>{@code mixin/**}</b>: class names; the Mixin configs and the JVMTI spec
 *       strings are rewritten. Handler members stay (the native bridge resolves them
 *       by name).</li>
 *   <li><b>{@code runtime/**}</b>: class names, except {@code NativeBodyHooks} -
 *       {@code eucaliptus_loader.dll} loads it by literal name and calls its static
 *       methods by name.</li>
 *   <li><b>Never renamed</b>: {@code EucaliptusClient} (Fabric entrypoint) and the
 *       corz family (its native qvm VM resolves members by name, and it is already
 *       opaque).</li>
 * </ul>
 *
 * <p>Member rules in the free packages:</p>
 * <ul>
 *   <li>{@code private} methods and fields - never part of an external contract;</li>
 *   <li>{@code static} methods - resolved by explicit owner, not by overriding;</li>
 *   <li>non-private instance methods of a {@code final} class whose ancestry is
 *       entirely inside the mod and which no supertype declares - i.e. genuine
 *       leaf methods that override nothing.</li>
 * </ul>
 * <p>Everything that overrides a Minecraft/Fabric method (screens, {@code Runnable},
 * {@code AutoCloseable}, ...) is therefore left untouched, as are enums, records and
 * interfaces. The transform changes no branch targets and no stack shape, so the
 * original {@code StackMapTable} and max-stack values stay valid - hence
 * {@code ClassWriter(0)}, no frame recomputation, no {@code VerifyError}.</p>
 *
 * <p>Usage: {@code Main <in.jar> <out.jar> [extra,rename,skip,prefixes]}</p>
 */
public final class Main {

    private static final String DECRYPT_OWNER = "com/eucaliptus/client/runtime/ObfStrings";
    private static final String DECRYPT_NAME = "d";
    private static final String DECRYPT_DESC = "(Ljava/lang/String;)Ljava/lang/String;";

    /** Key schedule constants; the tool and the generated decryptor must share them. */
    private static final int SEED = 0x5A;
    private static final int STEP = 0x9E3779B1;

    /** Packages whose *class* names must stay: resolved dynamically (see the javadoc). */
    private static final String[] CLASS_SKIP = {
            "com/corz/",
            "gg/corz/",
            "corzbot/",
            "de/neo/uhcbot/"
    };

    /**
     * Exact names that must never move: the Fabric entrypoint and the JNI bridge.
     * {@code eucaliptus_loader.dll} resolves both by literal class name
     * ({@code LoadThrough(..., "com.eucaliptus.client.runtime.NativeBodyHooks")})
     * and calls its static methods by name, so neither may be renamed.
     */
    private static final Set<String> CLASS_SKIP_EXACT = Set.of(
            "com/eucaliptus/client/EucaliptusClient",
            "com/eucaliptus/client/runtime/NativeBodyHooks");

    /** Packages whose member names must stay: Gson binds {@code LicenseConfig} fields. */
    private static final String[] MEMBER_SKIP = {
            "com/eucaliptus/client/mixin/",
            "com/eucaliptus/client/runtime/",
            "com/eucaliptus/client/license/",
            "com/corz/",
            "gg/corz/",
            "corzbot/",
            "de/neo/uhcbot/"
    };

    /**
     * Packages where only members that cannot participate in dispatch are renamed
     * ({@code private} fields/methods and {@code static} methods). The module/ai
     * internals are the actual product, so they get hidden.
     */
    private static final String[] MEMBER_PRIVATE_STATIC = {
            "com/eucaliptus/client/module/",
            "com/eucaliptus/client/ai/"
    };

    /**
     * Packages that use a stable, content-derived class name instead of a
     * per-build counter. The module list lives in the license payload, which is
     * generated independently of a specific build; hashing the original name keeps
     * the obfuscated names stable as long as the class itself is unchanged, so a
     * payload stays valid across rebuilds and adding one module does not shuffle
     * every other name.
     */
    private static final String[] STABLE_NAME_PACKAGES = {
            "com/eucaliptus/client/module/",
            "com/eucaliptus/client/ai/"
    };

    /** Packages whose string literals stay readable (native dispatch / already opaque). */
    private static final String[] STRING_SKIP = {
            "com/corz/",
            "gg/corz/",
            "corzbot/",
            "de/neo/uhcbot/"
    };

    /** Object / enum / serialization names that must never be renamed. */
    private static final Set<String> RESERVED_METHODS = Set.of(
            "toString", "equals", "hashCode", "clone", "finalize",
            "values", "valueOf", "main",
            "readObject", "writeObject", "readResolve", "writeReplace",
            "serialVersionUID");

    private static final String MARKER_ENTRY = "META-INF/eucaliptus.obf";

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("usage: Main <in.jar> <out.jar> [extra,rename,skip,prefixes]");
            System.exit(2);
        }
        Path in = Path.of(args[0]);
        Path out = Path.of(args[1]);

        List<String> classSkip = new ArrayList<>(List.of(CLASS_SKIP));
        List<String> memberSkip = new ArrayList<>(List.of(MEMBER_SKIP));
        if (args.length >= 3 && !args[2].isBlank()) {
            for (String raw : args[2].split(",")) {
                String p = raw.trim().replace('.', '/');
                if (p.isEmpty()) continue;
                if (!p.endsWith("/")) p = p + "/";
                classSkip.add(p);
                memberSkip.add(p);
            }
        }

        // ---- pass 1: read every class and build the model --------------------
        Map<String, byte[]> bytes = new LinkedHashMap<>();
        Map<String, ClassInfo> infos = new TreeMap<>();
        try (ZipFile zip = new ZipFile(in.toFile())) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory() || !entry.getName().endsWith(".class")) continue;
                String name = entry.getName();
                if (name.startsWith("META-INF/") || name.endsWith("module-info.class")) continue;
                byte[] data;
                try (InputStream is = zip.getInputStream(entry)) {
                    data = is.readAllBytes();
                }
                bytes.put(name, data);
                ClassInfo info = collect(data);
                if (info.name != null) infos.put(info.name, info);
            }
        }

        // ---- build the mappings ---------------------------------------------
        Map<String, String> classMap = new HashMap<>();
        Map<String, String> fieldMap = new HashMap<>();
        Map<String, String> methodMap = new HashMap<>();
        computeClassNames(infos, classSkip, classMap);
        computeMembers(infos, memberSkip, fieldMap, methodMap);

        // Class references embedded in string literals (BUNDLED_MODULES,
        // Test1MixinPlugin.VM_RUNTIME, plugin names, ...) must follow the rename.
        Map<String, String> literalMap = new HashMap<>();
        for (Map.Entry<String, String> e : classMap.entrySet()) {
            literalMap.put(e.getKey().replace('/', '.'), e.getValue().replace('/', '.'));
        }

        writeNameMap(out, classMap);

        // ---- pass 2: rewrite every class ------------------------------------
        // `jar` writes to build/devlibs, so build/libs may not exist yet after a
        // clean; create it before opening the output stream.
        Path parent = out.toAbsolutePath().getParent();
        if (parent != null) Files.createDirectories(parent);

        int encrypted = 0;
        boolean anyEncrypted = false;
        try (ZipFile zip = new ZipFile(in.toFile());
             ZipOutputStream zos = new ZipOutputStream(
                     new BufferedOutputStream(Files.newOutputStream(out)))) {

            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String entryName = entry.getName();
                byte[] data;
                try (InputStream is = zip.getInputStream(entry)) {
                    data = is.readAllBytes();
                }

                String outName = entryName;
                byte[] result = data;
                if (!entry.isDirectory() && entryName.endsWith(".class")
                        && !entryName.startsWith("META-INF/")
                        && !entryName.endsWith("module-info.class")) {
                    String internal = entryName.substring(0, entryName.length() - ".class".length());
                    ClassWriter writer = new ClassWriter(0);
                    // Outermost first: remap names, then conceal strings, then drop
                    // debug metadata, then emit. Frames/stack are never touched.
                    ClassVisitor chain = new SourceScrubber(writer);
                    StringEncryptor encryptor = null;
                    if (!matches(internal, STRING_SKIP) && !internal.equals(DECRYPT_OWNER)) {
                        encryptor = new StringEncryptor(chain, literalMap);
                        chain = encryptor;
                    }
                    ClassRemapper remapper = new ClassRemapper(chain,
                            new ObfRemapper(infos, classMap, fieldMap, methodMap));

                    try {
                        new ClassReader(data).accept(remapper, 0);
                    } catch (Throwable t) {
                        throw new IllegalStateException("failed to transform " + entryName, t);
                    }
                    result = writer.toByteArray();
                    if (encryptor != null) {
                        encrypted += encryptor.count;
                        anyEncrypted |= encryptor.count > 0;
                    }
                    String mapped = classMap.get(internal);
                    if (mapped != null) outName = mapped + ".class";
                } else if (!entry.isDirectory() && entryName.endsWith(".mixins.json")) {
                    // Mixin configs list class names. Nothing else in the jar refers
                    // to them, so rewriting the JSON is enough.
                    result = rewriteMixinConfig(new String(data, StandardCharsets.UTF_8), classMap)
                            .getBytes(StandardCharsets.UTF_8);
                }

                ZipEntry copy = new ZipEntry(outName);
                if (entry.getTime() != -1L) copy.setTime(entry.getTime());
                zos.putNextEntry(copy);
                zos.write(result);
                zos.closeEntry();
            }

            if (anyEncrypted) {
                ZipEntry dec = new ZipEntry(DECRYPT_OWNER + ".class");
                zos.putNextEntry(dec);
                zos.write(genDecryptor());
                zos.closeEntry();
            }

            String marker = "eucaliptus-obf 1\n"
                    + "renamed-classes=" + classMap.size() + "\n"
                    + "renamed-members=" + (fieldMap.size() + methodMap.size()) + "\n"
                    + "encrypted-strings=" + encrypted + "\n";
            ZipEntry markerEntry = new ZipEntry(MARKER_ENTRY);
            zos.putNextEntry(markerEntry);
            zos.write(marker.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }

        System.out.println("[obfuscator] classes=" + infos.size()
                + " renamedClasses=" + classMap.size()
                + " renamedMembers=" + (fieldMap.size() + methodMap.size())
                + " strings=" + encrypted
                + " decryptor=" + (anyEncrypted ? "added" : "none"));
    }

    // ---------------------------------------------------------------- model

    private static final class ClassInfo {
        String name;
        String superName;
        int access;
        List<String> interfaces = new ArrayList<>();
        List<MemberInfo> fields = new ArrayList<>();
        List<MemberInfo> methods = new ArrayList<>();
    }

    private static final class MemberInfo {
        final String name;
        final String desc;
        final int access;

        MemberInfo(String name, String desc, int access) {
            this.name = name;
            this.desc = desc;
            this.access = access;
        }
    }

    private static ClassInfo collect(byte[] data) {
        ClassInfo info = new ClassInfo();
        new ClassReader(data).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public void visit(int version, int access, String name, String signature,
                              String superName, String[] interfaces) {
                info.name = name;
                info.access = access;
                info.superName = superName;
                if (interfaces != null) {
                    for (String i : interfaces) info.interfaces.add(i);
                }
            }

            @Override
            public FieldVisitor visitField(int access, String name, String descriptor,
                                           String signature, Object value) {
                info.fields.add(new MemberInfo(name, descriptor, access));
                return null;
            }

            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor,
                                             String signature, String[] exceptions) {
                info.methods.add(new MemberInfo(name, descriptor, access));
                return null;
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return info;
    }

    // ---------------------------------------------------------------- mapping

    private static void computeClassNames(Map<String, ClassInfo> infos, List<String> skip,
                                          Map<String, String> classMap) {
        Map<String, Set<String>> used = new HashMap<>();
        for (String name : infos.keySet()) {
            used.computeIfAbsent(packageOf(name), k -> new HashSet<>()).add(simpleOf(name));
        }

        Map<String, Integer> counters = new HashMap<>();
        for (ClassInfo info : infos.values()) {
            if (skipRename(info.name, skip)) continue;
            if (info.name.contains("$")) {
                // Nested class: only move it when its outer class moved, and keep the
                // $ suffix so InnerClasses / getSimpleName stay coherent.
                String outer = info.name.substring(0, info.name.indexOf('$'));
                String mappedOuter = classMap.get(outer);
                if (mappedOuter != null) {
                    classMap.put(info.name, mappedOuter + info.name.substring(info.name.indexOf('$')));
                }
                continue;
            }
            String pkg = packageOf(info.name);
            Set<String> names = used.computeIfAbsent(pkg, k -> new HashSet<>());
            String fresh;
            if (matches(info.name, STABLE_NAME_PACKAGES)) {
                // Content-derived, so the name does not move when other classes are
                // added/removed. Collisions are astronomically unlikely; if one does
                // happen, a deterministic suffix keeps both classes distinct.
                fresh = stableName(info.name);
                while (!names.add(fresh)) fresh = fresh + "a";
            } else {
                int index = counters.getOrDefault(pkg, 0);
                do {
                    fresh = nextName(index++);
                } while (names.contains(fresh));
                counters.put(pkg, index);
                names.add(fresh);
            }
            classMap.put(info.name, pkg.isEmpty() ? fresh : pkg + "/" + fresh);
        }
    }

    /**
     * Stable short name for a class, derived from its original internal name.
     * Ten lowercase letters (each nibble mapped to {@code a..p}) give ~40 bits,
     * enough that collisions inside one package are negligible.
     */
    private static String stableName(String internal) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(internal.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(10);
            for (int i = 0; i < 5; i++) {
                sb.append((char) ('a' + ((hash[i] >> 4) & 0xF)));
                sb.append((char) ('a' + (hash[i] & 0xF)));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /**
     * Writes {@code old.fqcn -> new.fqcn} for the stable-name packages next to the
     * output jar. {@code licensing/payload/generate-payload.py --map} uses it to
     * translate the module list, because the payload is the only place that still
     * refers to modules by name.
     */
    private static void writeNameMap(Path out, Map<String, String> classMap) throws Exception {
        TreeMap<String, String> sorted = new TreeMap<>();
        for (Map.Entry<String, String> e : classMap.entrySet()) {
            if (!matches(e.getKey(), STABLE_NAME_PACKAGES)) continue;
            sorted.put(e.getKey().replace('/', '.'), e.getValue().replace('/', '.'));
        }
        StringBuilder sb = new StringBuilder("{\n");
        int i = 0;
        for (Map.Entry<String, String> e : sorted.entrySet()) {
            sb.append("  \"").append(e.getKey()).append("\": \"").append(e.getValue()).append('"');
            if (++i < sorted.size()) sb.append(',');
            sb.append('\n');
        }
        sb.append("}\n");

        Path parent = out.toAbsolutePath().getParent();
        if (parent == null) return;
        Files.createDirectories(parent);
        Path target = parent.resolve("obfuscation-map.json");
        Files.writeString(target, sb.toString(), StandardCharsets.UTF_8);
        System.out.println("[obfuscator] name map -> " + target);
    }

    /** Rewrites the class names listed by a Mixin config (package stays the same). */
    private static String rewriteMixinConfig(String json, Map<String, String> classMap) {
        String result = json;
        boolean ownPackage = json.matches("(?s).*\"package\"\\s*:\\s*\"com\\.eucaliptus\\.client\\.mixin\".*");
        for (Map.Entry<String, String> e : classMap.entrySet()) {
            String oldName = e.getKey();
            if (!oldName.startsWith("com/eucaliptus/client/mixin/")) continue;
            String newName = e.getValue();
            // Simple names are relative to the config's "package". That only means
            // our classes when the config declares our package; test1.mixins.json
            // uses com.corz.client.mixins and happens to contain same-named corz
            // mixins, so those entries must not be touched.
            if (ownPackage) {
                result = result.replace("\"" + simpleOf(oldName) + "\"", "\"" + simpleOf(newName) + "\"");
            }
            // Fully-qualified references (plugin, FQCN entries) are unambiguous.
            result = result.replace("\"" + oldName.replace('/', '.') + "\"",
                    "\"" + newName.replace('/', '.') + "\"");
        }
        return result;
    }

    /** How much of a class's member set may be renamed. */
    private enum MemberMode { NONE, PRIVATE_STATIC, FULL }

    private static MemberMode memberMode(String internal, List<String> memberSkip) {
        if (matches(internal, memberSkip.toArray(new String[0]))) return MemberMode.NONE;
        if (matches(internal, MEMBER_PRIVATE_STATIC)) return MemberMode.PRIVATE_STATIC;
        return MemberMode.FULL;
    }

    private static void computeMembers(Map<String, ClassInfo> infos, List<String> skip,
                                       Map<String, String> fieldMap,
                                       Map<String, String> methodMap) {
        Map<String, Boolean> externalCache = new HashMap<>();

        // Field/method resolution is by name+descriptor and searches the runtime
        // class first, then its superclasses. Two renamed members with the same
        // name+descriptor in a hierarchy (one static, one instance) make a
        // getfield/putfield resolve to the wrong one and throw
        // IncompatibleClassChangeError (Expected non-static field ...).
        // Keeping every renamed name globally unique, and pre-seeding the set
        // with all original names, makes that impossible.
        Set<String> globalFieldNames = new HashSet<>();
        Set<String> globalMethodNames = new HashSet<>();
        for (ClassInfo info : infos.values()) {
            for (MemberInfo f : info.fields) globalFieldNames.add(f.name);
            for (MemberInfo m : info.methods) globalMethodNames.add(m.name);
        }
        int[] fieldCounter = {0};
        int[] methodCounter = {0};

        for (ClassInfo info : infos.values()) {
            // The Fabric entrypoint class is invoked reflectively by method name.
            if (CLASS_SKIP_EXACT.contains(info.name)) continue;

            MemberMode mode = memberMode(info.name, skip);
            if (mode == MemberMode.NONE) continue;
            if (isEnum(info) || isRecord(info) || isAnnotation(info) || isInterface(info)) continue;

            for (MemberInfo field : info.fields) {
                if ((field.access & (Opcodes.ACC_SYNTHETIC | Opcodes.ACC_ENUM)) != 0) continue;
                if (field.name.equals("serialVersionUID") || field.name.startsWith("this$")
                        || field.name.startsWith("$")) {
                    continue;
                }
                // In module/ai only private fields move: a non-private one may be
                // part of an API another bundled class reads by name through the
                // payload/config layer.
                if (mode == MemberMode.PRIVATE_STATIC
                        && (field.access & Opcodes.ACC_PRIVATE) == 0) {
                    continue;
                }
                fieldMap.put(key(info.name, field.name, field.desc),
                        freshName(globalFieldNames, fieldCounter));
            }

            boolean finalClass = (info.access & Opcodes.ACC_FINAL) != 0;
            boolean externalSuper = hasExternalSuper(info, infos, externalCache);

            for (MemberInfo method : info.methods) {
                if (method.name.equals("<init>") || method.name.equals("<clinit>")) continue;
                if ((method.access & (Opcodes.ACC_SYNTHETIC | Opcodes.ACC_BRIDGE)) != 0) continue;
                // Native methods are bound by name (JNA Native.register / JNI).
                if ((method.access & Opcodes.ACC_NATIVE) != 0) continue;
                if (RESERVED_METHODS.contains(method.name)) continue;

                boolean rename;
                if (mode == MemberMode.PRIVATE_STATIC) {
                    // Never virtual and never reflection-visible by contract.
                    rename = (method.access & (Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC)) != 0;
                } else {
                    rename = (method.access & Opcodes.ACC_PRIVATE) != 0
                            || (method.access & Opcodes.ACC_STATIC) != 0
                            || (finalClass && !externalSuper
                                && !superDeclares(info, method.name, method.desc, infos));
                }
                if (!rename) continue;
                methodMap.put(key(info.name, method.name, method.desc),
                        freshName(globalMethodNames, methodCounter));
            }
        }
    }

    private static boolean skipRename(String internal, List<String> prefixes) {
        if (CLASS_SKIP_EXACT.contains(internal)) return true;
        return matches(internal, prefixes.toArray(new String[0]));
    }

    private static boolean matches(String internal, String[] prefixes) {
        for (String p : prefixes) {
            if (internal.startsWith(p)) return true;
        }
        return false;
    }

    private static boolean hasExternalSuper(ClassInfo info, Map<String, ClassInfo> infos,
                                            Map<String, Boolean> cache) {
        Boolean cached = cache.get(info.name);
        if (cached != null) return cached;

        boolean external = false;
        Deque<String> queue = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        if (info.superName != null) queue.add(info.superName);
        queue.addAll(info.interfaces);
        while (!queue.isEmpty()) {
            String type = queue.poll();
            if (type == null || !seen.add(type) || type.equals("java/lang/Object")) continue;
            ClassInfo parent = infos.get(type);
            if (parent == null) {
                external = true;
                break;
            }
            if (parent.superName != null) queue.add(parent.superName);
            queue.addAll(parent.interfaces);
        }
        cache.put(info.name, external);
        return external;
    }

    private static boolean superDeclares(ClassInfo info, String name, String desc,
                                         Map<String, ClassInfo> infos) {
        Deque<String> queue = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        if (info.superName != null) queue.add(info.superName);
        queue.addAll(info.interfaces);
        while (!queue.isEmpty()) {
            String type = queue.poll();
            if (type == null || !seen.add(type) || type.equals("java/lang/Object")) continue;
            ClassInfo parent = infos.get(type);
            if (parent == null) continue;
            for (MemberInfo m : parent.methods) {
                if (m.name.equals(name) && m.desc.equals(desc)) return true;
            }
            if (parent.superName != null) queue.add(parent.superName);
            queue.addAll(parent.interfaces);
        }
        return false;
    }

    private static boolean isEnum(ClassInfo info) {
        return (info.access & Opcodes.ACC_ENUM) != 0;
    }

    private static boolean isRecord(ClassInfo info) {
        return (info.access & Opcodes.ACC_RECORD) != 0;
    }

    private static boolean isAnnotation(ClassInfo info) {
        return (info.access & Opcodes.ACC_ANNOTATION) != 0;
    }

    private static boolean isInterface(ClassInfo info) {
        return (info.access & Opcodes.ACC_INTERFACE) != 0;
    }

    private static String freshName(Set<String> used, int[] counter) {
        String name;
        do {
            name = nextName(counter[0]++);
        } while (!used.add(name));
        return name;
    }

    /** 0 -> a, 25 -> z, 26 -> aa, ... (same shape as ProGuard's default names). */
    private static String nextName(int index) {
        StringBuilder sb = new StringBuilder();
        int n = index;
        do {
            sb.insert(0, (char) ('a' + (n % 26)));
            n = n / 26 - 1;
        } while (n >= 0);
        return sb.toString();
    }

    private static String packageOf(String internal) {
        int slash = internal.lastIndexOf('/');
        return slash < 0 ? "" : internal.substring(0, slash);
    }

    private static String simpleOf(String internal) {
        int slash = internal.lastIndexOf('/');
        return slash < 0 ? internal : internal.substring(slash + 1);
    }

    private static String key(String owner, String name, String desc) {
        return owner + '\u0000' + name + '\u0000' + desc;
    }

    /**
     * Drops debug metadata that would otherwise leak the original source layout:
     * {@code SourceFile} (decompilers print "NetworkUtils.java" next to a renamed
     * class), {@code SourceDebugExtension}, the local variable table and
     * {@code MethodParameters}. Line numbers are kept so crash reports still point
     * at a line, but a decompiler can no longer show {@code killAura} or
     * {@code reachDistance} - it gets {@code var1}, {@code var2}.
     */
    private static final class SourceScrubber extends ClassVisitor {
        SourceScrubber(ClassVisitor cv) {
            super(Opcodes.ASM9, cv);
        }

        @Override
        public void visitSource(String source, String debug) {
            // Deliberately dropped.
        }

        @Override
        public MethodVisitor visitMethod(int access, String name, String descriptor,
                                         String signature, String[] exceptions) {
            MethodVisitor mv = super.visitMethod(access, name, descriptor, signature, exceptions);
            if (mv == null) return null;
            return new MethodVisitor(Opcodes.ASM9, mv) {
                @Override
                public void visitLocalVariable(String name, String descriptor, String signature,
                                               Label start, Label end, int index) {
                    // Dropped: variable names are half of a decompiled method's readability.
                }

                @Override
                public void visitParameter(String name, int access) {
                    // Dropped: MethodParameters attribute.
                }
            };
        }
    }

    // ---------------------------------------------------------------- remapper

    private static final class ObfRemapper extends Remapper {
        private final Map<String, ClassInfo> infos;
        private final Map<String, String> classMap;
        private final Map<String, String> fieldMap;
        private final Map<String, String> methodMap;

        ObfRemapper(Map<String, ClassInfo> infos, Map<String, String> classMap,
                    Map<String, String> fieldMap, Map<String, String> methodMap) {
            this.infos = infos;
            this.classMap = classMap;
            this.fieldMap = fieldMap;
            this.methodMap = methodMap;
        }

        @Override
        public String map(String internalName) {
            String mapped = classMap.get(internalName);
            return mapped != null ? mapped : internalName;
        }

        @Override
        public String mapFieldName(String owner, String name, String descriptor) {
            String type = owner;
            for (int guard = 0; type != null && guard < 64; guard++) {
                String mapped = fieldMap.get(key(type, name, descriptor));
                if (mapped != null) return mapped;
                ClassInfo info = infos.get(type);
                if (info == null) break;
                type = info.superName;
            }
            return name;
        }

        @Override
        public String mapMethodName(String owner, String name, String descriptor) {
            String type = owner;
            for (int guard = 0; type != null && guard < 64; guard++) {
                String mapped = methodMap.get(key(type, name, descriptor));
                if (mapped != null) return mapped;
                ClassInfo info = infos.get(type);
                if (info == null) break;
                type = info.superName;
            }
            return name;
        }

        @Override
        public String mapInvokeDynamicMethodName(String name, String descriptor) {
            // Synthetic lambda bodies are never renamed, so the indy name it points
            // at must stay exactly as-is.
            return name;
        }
    }

    // ---------------------------------------------------------------- strings

    /** Mirrors the generated decryptor: XOR the UTF-8 bytes with the key schedule, then base64. */
    static String encrypt(String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < b.length; i++) {
            b[i] ^= (byte) (SEED ^ (i * STEP));
        }
        return Base64.getEncoder().encodeToString(b);
    }

    private static final class StringEncryptor extends ClassVisitor {
        final ClassVisitor cv;
        final Map<String, String> literalMap;
        int count;

        StringEncryptor(ClassVisitor cv, Map<String, String> literalMap) {
            super(Opcodes.ASM9, cv);
            this.cv = cv;
            this.literalMap = literalMap;
        }

        @Override
        public MethodVisitor visitMethod(int access, String name, String descriptor,
                                         String signature, String[] exceptions) {
            MethodVisitor mv = super.visitMethod(access, name, descriptor, signature, exceptions);
            if (mv == null) return null;
            return new MethodVisitor(Opcodes.ASM9, mv) {
                @Override
                public void visitLdcInsn(Object value) {
                    if (value instanceof String s) {
                        count++;
                        String mapped = literalMap.getOrDefault(s, s);
                        super.visitLdcInsn(encrypt(mapped));
                        super.visitMethodInsn(Opcodes.INVOKESTATIC,
                                DECRYPT_OWNER, DECRYPT_NAME, DECRYPT_DESC, false);
                    } else {
                        super.visitLdcInsn(value);
                    }
                }
            };
        }
    }

    // ---------------------------------------------------------------- decryptor

    /** Builds {@code ObfStrings.d(String) -> String} from scratch with ASM. */
    private static byte[] genDecryptor() {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS) {
            @Override
            protected String getCommonSuperClass(String a, String b) {
                try {
                    return super.getCommonSuperClass(a, b);
                } catch (Throwable t) {
                    return "java/lang/Object";
                }
            }
        };
        cw.visit(Opcodes.V21,
                Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL | Opcodes.ACC_SUPER,
                DECRYPT_OWNER, null, "java/lang/Object", null);

        MethodVisitor ctor = cw.visitMethod(Opcodes.ACC_PRIVATE, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();

        MethodVisitor m = cw.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, DECRYPT_NAME, DECRYPT_DESC, null, null);
        m.visitCode();

        // byte[] b = Base64.getDecoder().decode(s);
        m.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/Base64",
                "getDecoder", "()Ljava/util/Base64$Decoder;", false);
        m.visitVarInsn(Opcodes.ALOAD, 0);
        m.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/util/Base64$Decoder",
                "decode", "(Ljava/lang/String;)[B", false);
        m.visitVarInsn(Opcodes.ASTORE, 1);

        // int i = 0;
        m.visitInsn(Opcodes.ICONST_0);
        m.visitVarInsn(Opcodes.ISTORE, 2);

        Label loop = new Label();
        Label end = new Label();
        m.visitLabel(loop);
        // while (i < b.length)
        m.visitVarInsn(Opcodes.ILOAD, 2);
        m.visitVarInsn(Opcodes.ALOAD, 1);
        m.visitInsn(Opcodes.ARRAYLENGTH);
        m.visitJumpInsn(Opcodes.IF_ICMPGE, end);
        // b[i] ^= (byte)(SEED ^ (i * STEP));
        m.visitVarInsn(Opcodes.ALOAD, 1);
        m.visitVarInsn(Opcodes.ILOAD, 2);
        m.visitVarInsn(Opcodes.ALOAD, 1);
        m.visitVarInsn(Opcodes.ILOAD, 2);
        m.visitInsn(Opcodes.BALOAD);
        m.visitLdcInsn(SEED);
        m.visitVarInsn(Opcodes.ILOAD, 2);
        m.visitLdcInsn(STEP);
        m.visitInsn(Opcodes.IMUL);
        m.visitInsn(Opcodes.IXOR);
        m.visitInsn(Opcodes.I2B);
        m.visitInsn(Opcodes.IXOR);
        m.visitInsn(Opcodes.BASTORE);
        // i++
        m.visitIincInsn(2, 1);
        m.visitJumpInsn(Opcodes.GOTO, loop);

        m.visitLabel(end);
        // return new String(b, StandardCharsets.UTF_8).intern();
        m.visitTypeInsn(Opcodes.NEW, "java/lang/String");
        m.visitInsn(Opcodes.DUP);
        m.visitVarInsn(Opcodes.ALOAD, 1);
        m.visitFieldInsn(Opcodes.GETSTATIC, "java/nio/charset/StandardCharsets",
                "UTF_8", "Ljava/nio/charset/Charset;");
        m.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/String",
                "<init>", "([BLjava/nio/charset/Charset;)V", false);
        m.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/String",
                "intern", "()Ljava/lang/String;", false);
        m.visitInsn(Opcodes.ARETURN);

        m.visitMaxs(0, 0);
        m.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private Main() {
    }
}