package net.macrodetector.provenance;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public final class ProvenanceVerifier {
    public static final String PROFILE_A_VERSION = "4.1.17-beta";
    public static final String PROFILE_B_VERSION = "2.5.10";
    public static final String PROFILE_A_SHA256 =
        "c4ba008770a806e4619f05524be851918dfc6795f73d8f88359e17253af6aad4";
    public static final String PROFILE_B_SHA256 =
        "fe33081f207d59cbcbafe68b81c660b665b180536b729195cb85193e6745d2ce";

    public static final String[] COLUMNS = {
        "id", "client", "version", "artifact_sha256", "class_entry", "class_sha256",
        "method", "descriptor", "bci", "insn_hex", "constant", "value", "check_ids"
    };

    public record Row(
        String id, String client, String version, String artifactSha256,
        String classEntry, String classSha256, String method, String descriptor,
        int bci, String insnHex, String constant, String value, String checkIds
    ) {}

    public record Result(boolean ok, int structuralChecked, int jarRowsChecked, boolean jarsVerified, List<String> errors) {
        public String summary() {
            return "provenance structural=" + structuralChecked
                + " jarRows=" + jarRowsChecked
                + " jars=" + (jarsVerified ? "verified" : "not-found")
                + " errors=" + errors.size();
        }
    }

    private ProvenanceVerifier() {
    }

    public static void main(String[] args) throws Exception {
        Path manifest = args.length > 0
            ? Path.of(args[0])
            : Path.of(System.getenv().getOrDefault("PROVENANCE_MANIFEST", "evidence/constants.tsv"));
        Result result = verify(manifest);
        System.out.println(result.summary());
        for (String e : result.errors()) {
            System.out.println("  FAIL " + e);
        }
        if (!result.ok()) {
            System.exit(1);
        }
    }

    public static List<Row> readManifest(Path manifest) throws IOException {
        List<String> lines = Files.readAllLines(manifest, StandardCharsets.UTF_8);
        if (lines.isEmpty()) {
            throw new IOException("empty manifest: " + manifest);
        }
        String[] header = lines.get(0).split("\t", -1);
        if (!Arrays.equals(header, COLUMNS)) {
            throw new IOException("manifest header mismatch: expected " + Arrays.toString(COLUMNS)
                + " got " + Arrays.toString(header));
        }
        List<Row> rows = new ArrayList<>();
        for (int i = 1; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.isEmpty()) {
                continue;
            }
            String[] c = line.split("\t", -1);
            if (c.length != COLUMNS.length) {
                throw new IOException("row " + (i + 1) + " has " + c.length + " columns, expected 13");
            }
            rows.add(new Row(
                c[0], c[1], c[2], c[3], c[4], c[5], c[6], c[7],
                Integer.parseInt(c[8]), c[9], c[10], c[11], c[12]
            ));
        }
        return rows;
    }

    public static Result verify(Path manifest) throws IOException {
        List<String> errors = new ArrayList<>();
        List<Row> rows = readManifest(manifest);
        Map<String, Object> catalog = PinnedConstants.catalog();
        Set<String> seenConstants = new HashSet<>();
        Map<String, String> labelByClassSha = new HashMap<>();
        Map<String, String> classShaByLabel = new HashMap<>();

        for (Row r : rows) {
            if (!seenConstants.add(r.constant())) {
                errors.add("duplicate catalog symbol in manifest: " + r.constant());
            }
            Object cat = catalog.get(r.constant());
            if (cat == null) {
                errors.add("manifest symbol missing from PinnedConstants: " + r.constant());
                continue;
            }
            if (!valueMatches(cat, r.value())) {
                errors.add("catalog/manifest mismatch " + r.constant() + ": catalog=" + cat + " manifest=" + r.value());
            }
            if (!r.id().startsWith(r.client() + ".") || !r.id().endsWith("." + r.bci())) {
                errors.add("malformed row id " + r.id());
            }
            if (r.client().equals("profile_a")) {
                if (!PROFILE_A_VERSION.equals(r.version()) || !PROFILE_A_SHA256.equals(r.artifactSha256())) {
                    errors.add("wrong pinned artifact for " + r.constant());
                }
            } else if (r.client().equals("profile_b")) {
                if (!PROFILE_B_VERSION.equals(r.version()) || !PROFILE_B_SHA256.equals(r.artifactSha256())) {
                    errors.add("wrong pinned artifact for " + r.constant());
                }
            } else {
                errors.add("unknown client " + r.client() + " on " + r.constant());
            }
            String prevLabel = labelByClassSha.putIfAbsent(r.classSha256(), r.classEntry());
            if (prevLabel != null && !prevLabel.equals(r.classEntry())) {
                errors.add("inconsistent class label for " + r.constant() + ": " + prevLabel + " vs " + r.classEntry());
            }
            String prevSha = classShaByLabel.putIfAbsent(r.classEntry(), r.classSha256());
            if (prevSha != null && !prevSha.equals(r.classSha256())) {
                errors.add("class label reused for different bytecode: " + r.classEntry());
            }
        }
        for (String sym : catalog.keySet()) {
            if (!seenConstants.contains(sym)) {
                errors.add("PinnedConstants symbol absent from manifest: " + sym);
            }
        }

        boolean requireJars = "1".equals(System.getenv("PROVENANCE_REQUIRE_JARS"))
            || "true".equalsIgnoreCase(System.getenv("PROVENANCE_REQUIRE_JARS"));
        Path profileAJar = locateJar("PROFILE_A_JAR", "profile-a.jar");
        Path profileBJar = locateJar("PROFILE_B_JAR", "profile-b.jar");
        boolean jarsFound = profileAJar != null && profileBJar != null;
        int jarRows = 0;
        if (requireJars && !jarsFound) {
            errors.add("PROVENANCE_REQUIRE_JARS=1 but pinned artifacts not found (profile_a=" + profileAJar
                + ", profile_b=" + profileBJar + ")");
        }
        if (jarsFound) {
            Map<String, ZipFile> zips = new HashMap<>();
            try {
                ZipFile aZip = new ZipFile(profileAJar.toFile());
                ZipFile bZip = new ZipFile(profileBJar.toFile());
                zips.put("profile_a", aZip);
                zips.put("profile_b", bZip);
                checkJarHash(profileAJar, PROFILE_A_SHA256, errors);
                checkJarHash(profileBJar, PROFILE_B_SHA256, errors);
                Map<String, Map<String, String>> shaToEntry = new HashMap<>();
                shaToEntry.put("profile_a", indexClasses(aZip));
                shaToEntry.put("profile_b", indexClasses(bZip));
                Map<String, ClassFile> classCache = new HashMap<>();
                for (Row r : rows) {
                    ZipFile zip = zips.get(r.client());
                    if (zip == null) {
                        continue;
                    }
                    try {
                        Map<String, String> index = shaToEntry.get(r.client());
                        String entryName = index.get(r.classSha256());
                        if (entryName == null) {
                            errors.add("missing class bytes for sha256 " + r.classSha256() + " for " + r.constant());
                            continue;
                        }
                        String cacheKey = r.client() + "::" + r.classSha256();
                        ClassFile cf = classCache.get(cacheKey);
                        if (cf == null) {
                            ZipEntry entry = zip.getEntry(entryName);
                            if (entry == null) {
                                errors.add("missing class entry " + entryName + " for " + r.constant());
                                continue;
                            }
                            byte[] bytes;
                            try (InputStream in = zip.getInputStream(entry)) {
                                bytes = in.readAllBytes();
                            }
                            if (!sha256(bytes).equals(r.classSha256())) {
                                errors.add("class sha256 mismatch " + entryName + " for " + r.constant());
                            }
                            cf = ClassFile.parse(bytes);
                            classCache.put(cacheKey, cf);
                        }
                        verifyRow(r, cf, errors);
                        jarRows++;
                    } catch (Exception ex) {
                        errors.add("jar verification failed for " + r.constant() + ": " + ex);
                    }
                }
            } finally {
                for (ZipFile z : zips.values()) {
                    try {
                        z.close();
                    } catch (IOException ignored) {
                    }
                }
            }
        }
        return new Result(errors.isEmpty(), rows.size(), jarRows, jarsFound, errors);
    }

    private static Map<String, String> indexClasses(ZipFile zip) throws IOException {
        Map<String, String> bySha = new HashMap<>();
        Enumeration<? extends ZipEntry> entries = zip.entries();
        while (entries.hasMoreElements()) {
            ZipEntry entry = entries.nextElement();
            if (entry.isDirectory() || !entry.getName().endsWith(".class")) {
                continue;
            }
            byte[] bytes;
            try (InputStream in = zip.getInputStream(entry)) {
                bytes = in.readAllBytes();
            }
            bySha.put(sha256(bytes), entry.getName());
        }
        return bySha;
    }

    private static void verifyRow(Row r, ClassFile cf, List<String> errors) {
        boolean anyDecoded = false;
        boolean hexMatched = false;
        boolean valueMatched = false;
        String firstActual = null;
        for (MethodInfo m : cf.methods) {
            byte[] code = m.code();
            if (code == null || r.bci() < 0 || r.bci() >= code.length) {
                continue;
            }
            int len = Insn.length(code, r.bci());
            if (len <= 0 || r.bci() + len > code.length) {
                continue;
            }
            anyDecoded = true;
            String hex = hex(Arrays.copyOfRange(code, r.bci(), r.bci() + len));
            if (!hex.equals(r.insnHex())) {
                continue;
            }
            hexMatched = true;
            Object actual = Insn.resolve(cf, code, r.bci());
            if (actual == null) {
                continue;
            }
            if (firstActual == null) {
                firstActual = String.valueOf(actual);
            }
            Object expected = parseManifestValue(r.value());
            if (valueMatches(actual, expected)) {
                valueMatched = true;
                break;
            }
        }
        if (!anyDecoded) {
            errors.add("cannot decode instruction at BCI " + r.bci() + " for " + r.constant());
            return;
        }
        if (!hexMatched) {
            errors.add("instruction mismatch at BCI " + r.bci() + " for " + r.constant());
            return;
        }
        if (!valueMatched) {
            errors.add("resolved value mismatch " + r.constant() + ": jar=" + firstActual + " manifest=" + r.value());
        }
    }

    private static Object parseManifestValue(String raw) {
        try {
            return Double.parseDouble(raw);
        } catch (NumberFormatException e) {
            return raw;
        }
    }

    public static boolean valueMatches(Object a, Object b) {
        if (a == null || b == null) {
            return false;
        }
        if (a instanceof Number na && b instanceof Number nb) {
            return Math.abs(na.doubleValue() - nb.doubleValue()) <= 1e-6;
        }
        if (a instanceof Number na && b instanceof String sb) {
            try {
                return Math.abs(na.doubleValue() - Double.parseDouble(sb)) <= 1e-6;
            } catch (NumberFormatException ignored) {
                return false;
            }
        }
        if (a instanceof String sa && b instanceof Number nb) {
            try {
                return Math.abs(Double.parseDouble(sa) - nb.doubleValue()) <= 1e-6;
            } catch (NumberFormatException ignored) {
                return false;
            }
        }
        return String.valueOf(a).equals(String.valueOf(b));
    }

    private static Path locateJar(String envKey, String fileName) {
        String env = System.getenv(envKey);
        if (env != null && !env.isBlank()) {
            Path p = Path.of(env);
            if (Files.isRegularFile(p)) {
                return p.toAbsolutePath().normalize();
            }
        }
        String dir = System.getenv("PROVENANCE_JAR_DIR");
        if (dir != null && !dir.isBlank()) {
            Path p = Path.of(dir, fileName);
            if (Files.isRegularFile(p)) {
                return p.toAbsolutePath().normalize();
            }
        }
        return null;
    }

    private static void checkJarHash(Path jar, String expected, List<String> errors) throws IOException {
        byte[] bytes = Files.readAllBytes(jar);
        String sha = sha256(bytes);
        if (!sha.equals(expected)) {
            errors.add("artifact sha256 mismatch " + jar.getFileName() + ": expected " + expected + " got " + sha);
        }
    }

    public static String sha256(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return hex(md.digest(data));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static String hex(byte[] data) {
        StringBuilder sb = new StringBuilder(data.length * 2);
        for (byte b : data) {
            sb.append(Character.forDigit((b >> 4) & 0xf, 16));
            sb.append(Character.forDigit(b & 0xf, 16));
        }
        return sb.toString();
    }

    record MethodInfo(String name, String descriptor, byte[] code) {}

    static final class ClassFile {
        Object[] cp;
        final List<MethodInfo> methods = new ArrayList<>();

        static ClassFile parse(byte[] data) throws IOException {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
            int magic = in.readInt();
            if (magic != 0xCAFEBABE) {
                throw new IOException("bad class magic");
            }
            in.readUnsignedShort();
            in.readUnsignedShort();
            int cpCount = in.readUnsignedShort();
            ClassFile cf = new ClassFile();
            cf.cp = new Object[cpCount];
            for (int i = 1; i < cpCount; i++) {
                int tag = in.readUnsignedByte();
                switch (tag) {
                    case 1 -> cf.cp[i] = new CpUtf8(in.readUTF());
                    case 3 -> cf.cp[i] = new CpInt(in.readInt());
                    case 4 -> cf.cp[i] = new CpFloat(Float.intBitsToFloat(in.readInt()));
                    case 5 -> {
                        cf.cp[i] = new CpLong(in.readLong());
                        i++;
                    }
                    case 6 -> {
                        cf.cp[i] = new CpDouble(Double.longBitsToDouble(in.readLong()));
                        i++;
                    }
                    case 7 -> cf.cp[i] = new CpClass(in.readUnsignedShort());
                    case 8 -> cf.cp[i] = new CpString(in.readUnsignedShort());
                    case 9, 10, 11 -> cf.cp[i] = new CpRef(tag, in.readUnsignedShort(), in.readUnsignedShort());
                    case 12 -> cf.cp[i] = new CpNameType(in.readUnsignedShort(), in.readUnsignedShort());
                    case 15 -> cf.cp[i] = new CpHolder(in.readUnsignedByte(), in.readUnsignedShort());
                    case 16 -> cf.cp[i] = new CpHolder(16, in.readUnsignedShort());
                    case 17, 18 -> cf.cp[i] = new CpHolder(tag, in.readUnsignedShort(), in.readUnsignedShort());
                    case 19, 20 -> cf.cp[i] = new CpHolder(tag, in.readUnsignedShort());
                    default -> throw new IOException("unknown cp tag " + tag + " at " + i);
                }
            }
            in.readUnsignedShort();
            in.readUnsignedShort();
            in.readUnsignedShort();
            int ifaces = in.readUnsignedShort();
            for (int i = 0; i < ifaces; i++) {
                in.readUnsignedShort();
            }
            int fields = in.readUnsignedShort();
            for (int i = 0; i < fields; i++) {
                in.readUnsignedShort();
                in.readUnsignedShort();
                in.readUnsignedShort();
                skipAttributes(in);
            }
            int methodCount = in.readUnsignedShort();
            for (int i = 0; i < methodCount; i++) {
                int access = in.readUnsignedShort();
                int nameIdx = in.readUnsignedShort();
                int descIdx = in.readUnsignedShort();
                int attrCount = in.readUnsignedShort();
                byte[] code = null;
                for (int a = 0; a < attrCount; a++) {
                    int attrNameIdx = in.readUnsignedShort();
                    long attrLen = in.readInt() & 0xffffffffL;
                    String attrName = cf.utf8(attrNameIdx);
                    if ("Code".equals(attrName)) {
                        in.readUnsignedShort();
                        in.readUnsignedShort();
                        int codeLen = in.readInt();
                        code = new byte[codeLen];
                        in.readFully(code);
                        int excLen = in.readUnsignedShort();
                        for (int e = 0; e < excLen; e++) {
                            in.readUnsignedShort();
                            in.readUnsignedShort();
                            in.readUnsignedShort();
                            in.readUnsignedShort();
                        }
                        skipAttributes(in);
                    } else {
                        skipFully(in, attrLen);
                    }
                }
                if (code != null) {
                    cf.methods.add(new MethodInfo(cf.utf8(nameIdx), cf.utf8(descIdx), code));
                }
            }

            return cf;
        }

        MethodInfo findMethod(String name, String desc) {
            for (MethodInfo m : methods) {
                if (m.name.equals(name) && m.descriptor.equals(desc)) {
                    return m;
                }
            }
            return null;
        }

        String utf8(int idx) {
            Object o = cp[idx];
            return o instanceof CpUtf8 u ? u.value : null;
        }

        String className(int idx) {
            Object o = cp[idx];
            if (o instanceof CpClass c) {
                return utf8(c.nameIdx);
            }
            return null;
        }

        String nameType(int idx, boolean desc) {
            Object o = cp[idx];
            if (o instanceof CpNameType nt) {
                return utf8(desc ? nt.descIdx : nt.nameIdx);
            }
            return null;
        }

        Object resolveCpConstant(int idx) {
            Object o = cp[idx];
            if (o instanceof CpInt i) return (double) i.value;
            if (o instanceof CpFloat f) return (double) f.value;
            if (o instanceof CpLong l) return (double) l.value;
            if (o instanceof CpDouble d) return d.value;
            if (o instanceof CpString s) return utf8(s.stringIdx);
            if (o instanceof CpClass c) return className(idx);
            if (o instanceof CpRef ref) {
                String owner = className(ref.classIdx);
                String name = nameType(ref.nameTypeIdx, false);
                String desc = nameType(ref.nameTypeIdx, true);
                return owner + "." + name + ":" + desc;
            }
            return null;
        }

        private static void skipAttributes(DataInputStream in) throws IOException {
            int count = in.readUnsignedShort();
            for (int i = 0; i < count; i++) {
                in.readUnsignedShort();
                long len = in.readInt() & 0xffffffffL;
                skipFully(in, len);
            }
        }

        private static void skipFully(DataInputStream in, long len) throws IOException {
            long remaining = len;
            while (remaining > 0) {
                long skipped = in.skip(remaining);
                if (skipped <= 0) {
                    if (in.read() < 0) throw new IOException("truncated class file");
                    skipped = 1;
                }
                remaining -= skipped;
            }
        }
    }

    record CpUtf8(String value) {}
    record CpInt(int value) {}
    record CpFloat(float value) {}
    record CpLong(long value) {}
    record CpDouble(double value) {}
    record CpClass(int nameIdx) {}
    record CpString(int stringIdx) {}
    record CpRef(int tag, int classIdx, int nameTypeIdx) {}
    record CpNameType(int nameIdx, int descIdx) {}
    record CpHolder(int tag, int a, int b) {
        CpHolder(int tag, int a) {
            this(tag, a, 0);
        }
    }

    static final class Insn {

        private static final int[] LEN = new int[256];

        static {
            Arrays.fill(LEN, -2);

            for (int i = 0x00; i <= 0x0f; i++) LEN[i] = 1;
            LEN[0x10] = 2;
            LEN[0x11] = 3;
            LEN[0x12] = 2;
            LEN[0x13] = 3;
            LEN[0x14] = 3;
            for (int i = 0x15; i <= 0x19; i++) LEN[i] = 2;
            for (int i = 0x1a; i <= 0x35; i++) LEN[i] = 1;
            for (int i = 0x36; i <= 0x3a; i++) LEN[i] = 2;
            for (int i = 0x3b; i <= 0x83; i++) LEN[i] = 1;
            LEN[0x84] = 3;
            for (int i = 0x85; i <= 0x98; i++) LEN[i] = 1;
            for (int i = 0x99; i <= 0xa8; i++) LEN[i] = 3;
            LEN[0xa9] = 2;
            LEN[0xaa] = -1;
            LEN[0xab] = -1;
            for (int i = 0xac; i <= 0xb1; i++) LEN[i] = 1;
            for (int i = 0xb2; i <= 0xb8; i++) LEN[i] = 3;
            LEN[0xb9] = 5;
            LEN[0xba] = 5;
            LEN[0xbb] = 3;
            LEN[0xbc] = 2;
            LEN[0xbd] = 3;
            LEN[0xbe] = 1;
            LEN[0xbf] = 1;
            LEN[0xc0] = 3;
            LEN[0xc1] = 3;
            LEN[0xc2] = 1;
            LEN[0xc3] = 1;
            LEN[0xc4] = -1;
            LEN[0xc5] = 4;
            LEN[0xc6] = 3;
            LEN[0xc7] = 3;
            LEN[0xc8] = 5;
            LEN[0xc9] = 5;
            LEN[0xca] = 1;
            LEN[0xfe] = 1;
            LEN[0xff] = 1;
        }

        static int length(byte[] code, int pos) {
            int op = code[pos] & 0xff;
            int l = LEN[op];
            if (l >= 1) return l;
            if (l == -2) return -1;
            if (op == 0xc4) {
                int next = code[pos + 1] & 0xff;
                return next == 0x84 ? 6 : 4;
            }
            if (op == 0xaa) {
                int p = (pos + 4) & ~3;
                int low = readInt(code, p + 4);
                int high = readInt(code, p + 8);
                return (p - pos) + 12 + 4 * (high - low + 1);
            }
            if (op == 0xab) {
                int p = (pos + 4) & ~3;
                int npairs = readInt(code, p + 4);
                return (p - pos) + 8 + 8 * npairs;
            }
            return -1;
        }

        static Object resolve(ClassFile cf, byte[] code, int pos) {
            int op = code[pos] & 0xff;
            switch (op) {
                case 0x02: return -1.0;
                case 0x03, 0x04, 0x05, 0x06, 0x07, 0x08: return (double) (op - 0x03);
                case 0x10: return (double) code[pos + 1];
                case 0x11: return (double) (short) (((code[pos + 1] & 0xff) << 8) | (code[pos + 2] & 0xff));
                case 0x12: return cf.resolveCpConstant(code[pos + 1] & 0xff);
                case 0x13:
                case 0x14: return cf.resolveCpConstant(readU2(code, pos + 1));
                case 0xb2, 0xb3, 0xb4, 0xb5, 0xb6, 0xb7, 0xb8, 0xb9:
                    return cf.resolveCpConstant(readU2(code, pos + 1));
                case 0xbb, 0xbd, 0xc0, 0xc1:
                    return cf.resolveCpConstant(readU2(code, pos + 1));
                default:
                    return cf.resolveCpConstant(readU2(code, pos + 1));
            }
        }

        private static int readU2(byte[] b, int p) {
            return ((b[p] & 0xff) << 8) | (b[p + 1] & 0xff);
        }

        private static int readInt(byte[] b, int p) {
            return ((b[p] & 0xff) << 24) | ((b[p + 1] & 0xff) << 16)
                | ((b[p + 2] & 0xff) << 8) | (b[p + 3] & 0xff);
        }
    }
}
