import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLConnection;

/**
 * Serves one entry of the injected client JAR straight from memory.
 *
 * <p>Created by {@link MemJar} for a {@code memjar:/client.jar/<entry>} URL.
 * {@code jdk.internal.loader.URLClassPath} treats the root as a directory and
 * simply calls {@link #getInputStream()}, so no archive is ever copied to disk
 * (no {@code jar_cache*.tmp} in %TEMP%).</p>
 *
 * <p>Kept as a separate top-level class (no nested/anonymous classes) because it
 * is defined by the bootstrap loader straight from bytecode embedded in the
 * injected DLL - a nested class would have no class file to load.</p>
 */
public final class MemJarConnection extends URLConnection {
    public MemJarConnection(URL url) {
        super(url);
    }

    @Override
    public void connect() {
        // Nothing to do: the payload is already in memory.
    }

    @Override
    public InputStream getInputStream() throws IOException {
        return MemJar.open(url);
    }

    @Override
    public int getContentLength() {
        return MemJar.length(url);
    }

    @Override
    public long getContentLengthLong() {
        return MemJar.length(url);
    }

    @Override
    public String getContentType() {
        return "application/java-archive";
    }
}