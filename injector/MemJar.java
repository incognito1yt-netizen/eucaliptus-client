import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.net.URLStreamHandlerFactory;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.zip.Inflater;

/**
 * Registers a {@code memjar:} protocol that serves the injected client JAR from
 * memory, so Fabric's class loader can load the client without a plaintext jar
 * ever existing on disk (and without the JDK spilling one into %TEMP%).
 *
 * <p>{@link #install(byte[])} is called once by the native loader. It registers a
 * global {@link URLStreamHandlerFactory} and returns a URL that is handed to
 * {@code KnotClassLoader.addUrlFwd(URL)}.</p>
 *
 * <p><b>Why a directory-like URL.</b> The URL ends with {@code /}
 * ({@code memjar:/client.jar/}). {@code jdk.internal.loader.URLClassPath} then
 * creates a plain {@code Loader} (not a {@code JarLoader}) for it, and looks up
 * entries as {@code memjar:/client.jar/<entry>}. A {@code JarLoader} would open
 * the URL through {@code java.net.JarURLConnection}, and
 * {@code sun.net.www.protocol.jar.URLJarFile.retrieve} copies the whole archive
 * into {@code %TEMP%\jar_cache*.tmp} - exactly the plaintext-on-disk leak we are
 * avoiding. The plain {@code Loader} just calls {@code openStream()}, so entries
 * are decompressed straight from {@link #jar}.</p>
 *
 * <p>No nested or anonymous classes on purpose: this class and
 * {@link MemJarConnection} are defined by the bootstrap loader from bytecode
 * embedded in the injected DLL.</p>
 */
public final class MemJar extends URLStreamHandler implements URLStreamHandlerFactory {
    /** Virtual directory root used as the classpath entry. */
    static final String ROOT = "/client.jar/";

    private static volatile byte[] jar;
    /** entry name -&gt; {compressionMethod, dataOffset, compressedSize, uncompressedSize}. */
    private static volatile HashMap<String, long[]> index;
    private static boolean installed;

    /**
     * Entries inflated once and then served from memory.
     *
     * <p>{@code URLClassPath}'s plain {@code Loader} opens a stream to test whether
     * an entry exists and then opens it again to actually read it, and
     * {@code getContentLength()} used to inflate a third time. Without this cache
     * every class load paid for two or three full inflations of the same bytes.
     * Entries are immutable, so caching them is safe; the cap only keeps a huge
     * asset from being pinned twice.</p>
     */
    private static final java.util.concurrent.ConcurrentHashMap<String, byte[]> CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.atomic.AtomicLong CACHED_BYTES =
            new java.util.concurrent.atomic.AtomicLong();
    /** Largest single entry worth caching (bytes). */
    private static final int MAX_CACHED_ENTRY = 2 << 20;
    /** Upper bound on all cached entry bytes. */
    private static final long MAX_CACHED_TOTAL = 96L << 20;

    private MemJar() {
    }

    /**
     * Installs the protocol (once) and returns the URL to add to Fabric's loader.
     *
     * @throws MalformedURLException if the URL cannot be formed
     * @throws Error                 if another component already installed a
     *                               stream handler factory (the caller then
     *                               falls back to a file-backed jar)
     */
    public static synchronized URL install(byte[] bytes) throws MalformedURLException {
        if (bytes == null || bytes.length == 0) {
            throw new IllegalArgumentException("empty jar");
        }
        HashMap<String, long[]> built = buildIndex(bytes);
        if (built == null) {
            throw new IllegalArgumentException("not a zip archive");
        }
        jar = bytes;
        index = built;
        if (!installed) {
            URL.setURLStreamHandlerFactory(new MemJar());
            installed = true;
        }
        return new URL("memjar:" + ROOT);
    }

    @Override
    public URLStreamHandler createURLStreamHandler(String protocol) {
        return "memjar".equals(protocol) ? this : null;
    }

    @Override
    protected URLConnection openConnection(URL url) {
        return new MemJarConnection(url);
    }

    /** Returns the bytes of {@code path} ({@code /client.jar/<entry>}), or null. */
    static byte[] entry(String path) {
        String name = name(path);
        if (name == null) {
            return null;
        }
        byte[] hit = CACHE.get(name);
        if (hit != null) {
            return hit;
        }
        HashMap<String, long[]> idx = index;
        byte[] data = jar;
        if (idx == null || data == null) {
            return null;
        }
        long[] e = idx.get(name);
        if (e == null) {
            return null;
        }
        byte[] out = null;
        try {
            int method = (int) e[0];
            int off = (int) e[1];
            int csize = (int) e[2];
            int usize = (int) e[3];
            if (off < 0 || csize < 0 || usize < 0 || usize > (1 << 30)) {
                return null;
            }
            if (method == 0) {
                if ((long) off + csize > data.length) {
                    return null;
                }
                out = new byte[csize];
                System.arraycopy(data, off, out, 0, csize);
            } else if (method == 8) {
                if ((long) off + csize > data.length) {
                    return null;
                }
                out = new byte[usize];
                Inflater inf = new Inflater(true);
                try {
                    inf.setInput(data, off, csize);
                    int n = 0;
                    while (n < usize) {
                        int r = inf.inflate(out, n, usize - n);
                        if (r == 0) {
                            break;
                        }
                        n += r;
                    }
                } finally {
                    inf.end();
                }
            }
        } catch (Throwable ignored) {
            // fall through
        }
        if (out != null && out.length <= MAX_CACHED_ENTRY) {
            long total = CACHED_BYTES.addAndGet(out.length);
            if (total <= MAX_CACHED_TOTAL) {
                byte[] previous = CACHE.putIfAbsent(name, out);
                if (previous != null) {
                    CACHED_BYTES.addAndGet(-out.length);
                    return previous;
                }
            } else {
                CACHED_BYTES.addAndGet(-out.length);
            }
        }
        return out;
    }

    /** Entry name for a {@code /client.jar/<entry>} path, or null when unavailable. */
    private static String name(String path) {
        if (path == null || index == null || jar == null) {
            return null;
        }
        String raw;
        if (path.startsWith(ROOT)) {
            raw = path.substring(ROOT.length());
        } else if (path.startsWith("/")) {
            raw = path.substring(1);
        } else {
            raw = path;
        }
        return decode(raw);
    }

    // ---------------------------------------------------------------- zip index

    private static HashMap<String, long[]> buildIndex(byte[] b) {
        try {
            int eocd = findEocd(b);
            if (eocd < 0) {
                return null;
            }
            int total = u2(b, eocd + 10);
            long cdSize = u4(b, eocd + 12);
            long cdOff = u4(b, eocd + 16);
            if (cdOff <= 0 || cdSize <= 0 || cdOff + cdSize > b.length) {
                return null;
            }
            HashMap<String, long[]> map = new HashMap<>(total * 2 + 16);
            int p = (int) cdOff;
            int end = (int) (cdOff + cdSize);
            for (int i = 0; i < total; i++) {
                if (p + 46 > end || u4(b, p) != 0x02014b50L) {
                    return null;
                }
                int method = u2(b, p + 10);
                long csize = u4(b, p + 20);
                long usize = u4(b, p + 24);
                int nameLen = u2(b, p + 28);
                int extraLen = u2(b, p + 30);
                int commentLen = u2(b, p + 32);
                long localOff = u4(b, p + 42);
                if (p + 46 + nameLen + extraLen + commentLen > end) {
                    return null;
                }
                if (usize == 0xFFFFFFFFL || csize == 0xFFFFFFFFL || localOff == 0xFFFFFFFFL) {
                    long[] z = zip64(b, p + 46 + nameLen, extraLen, usize, csize, localOff);
                    if (z == null) {
                        return null;
                    }
                    usize = z[0];
                    csize = z[1];
                    localOff = z[2];
                }
                String name = new String(b, p + 46, nameLen, StandardCharsets.UTF_8);
                int dataOff = localDataOffset(b, (int) localOff);
                if (dataOff < 0) {
                    return null;
                }
                map.put(name, new long[]{method, dataOff, csize, usize});
                p += 46 + nameLen + extraLen + commentLen;
            }
            return map;
        } catch (Throwable t) {
            return null;
        }
    }

    private static int findEocd(byte[] b) {
        int min = Math.max(0, b.length - 22 - 0xFFFF);
        for (int i = b.length - 22; i >= min; i--) {
            if (u4(b, i) == 0x06054b50L) {
                int commentLen = u2(b, i + 20);
                if (i + 22 + commentLen == b.length) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static int localDataOffset(byte[] b, int localOff) {
        if (localOff < 0 || localOff + 30 > b.length || u4(b, localOff) != 0x04034b50L) {
            return -1;
        }
        int nameLen = u2(b, localOff + 26);
        int extraLen = u2(b, localOff + 28);
        long off = (long) localOff + 30 + nameLen + extraLen;
        return off > b.length ? -1 : (int) off;
    }

    /** Reads the ZIP64 extended information extra field. Returns {usize, csize, localOff}. */
    private static long[] zip64(byte[] b, int start, int len, long usize, long csize, long localOff) {
        int p = start;
        int end = start + len;
        while (p + 4 <= end) {
            int id = u2(b, p);
            int sz = u2(b, p + 2);
            if (p + 4 + sz > end) {
                return null;
            }
            if (id == 0x0001) {
                int q = p + 4;
                int qEnd = q + sz;
                if (usize == 0xFFFFFFFFL) {
                    if (q + 8 > qEnd) return null;
                    usize = u8(b, q);
                    q += 8;
                }
                if (csize == 0xFFFFFFFFL) {
                    if (q + 8 > qEnd) return null;
                    csize = u8(b, q);
                    q += 8;
                }
                if (localOff == 0xFFFFFFFFL) {
                    if (q + 8 > qEnd) return null;
                    localOff = u8(b, q);
                }
                return new long[]{usize, csize, localOff};
            }
            p += 4 + sz;
        }
        return null;
    }

    private static int u2(byte[] b, int i) {
        return (b[i] & 0xFF) | ((b[i + 1] & 0xFF) << 8);
    }

    private static long u4(byte[] b, int i) {
        return ((long) (b[i] & 0xFF))
                | ((long) (b[i + 1] & 0xFF) << 8)
                | ((long) (b[i + 2] & 0xFF) << 16)
                | ((long) (b[i + 3] & 0xFF) << 24);
    }

    private static long u8(byte[] b, int i) {
        return u4(b, i) | (u4(b, i + 4) << 32);
    }

    /** Decodes %XX escapes from the (already parsed) URL path. */
    private static String decode(String s) {
        if (s.indexOf('%') < 0) {
            return s;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '%' && i + 2 < s.length()) {
                int hi = hex(s.charAt(i + 1));
                int lo = hex(s.charAt(i + 2));
                if (hi >= 0 && lo >= 0) {
                    out.write((hi << 4) | lo);
                    i += 2;
                    continue;
                }
            }
            byte[] bytes = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
            out.write(bytes, 0, bytes.length);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static int hex(char c) {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        return -1;
    }

    // -------------------------------------------------------- connection support

    static InputStream open(URL url) throws IOException {
        byte[] bytes = entry(url.getPath());
        if (bytes == null) {
            throw new FileNotFoundException(url.toString());
        }
        return new ByteArrayInputStream(bytes);
    }

    static int length(URL url) {
        String name = name(url.getPath());
        if (name == null) {
            return -1;
        }
        HashMap<String, long[]> idx = index;
        long[] e = idx == null ? null : idx.get(name);
        if (e == null) {
            return -1;
        }
        // Uncompressed size straight from the index: never inflate just to measure.
        long size = e[3];
        if (size < 0 || size > Integer.MAX_VALUE) {
            return -1;
        }
        return (int) size;
    }
}