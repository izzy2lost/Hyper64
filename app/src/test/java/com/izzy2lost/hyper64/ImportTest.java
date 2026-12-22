// SPDX-License-Identifier: GPL-2.0-only
package com.izzy2lost.hyper64;

import static org.junit.Assert.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ImportTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    static byte[] archive(int value) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("example.bin"));
            zip.write(value);
        }
        return bytes.toByteArray();
    }

    static String install(File dir, String name, byte[] data, String table) throws IOException {
        return Sets.install(dir, name, new ByteArrayInputStream(data),
                new ByteArrayInputStream(table.getBytes(StandardCharsets.UTF_8)));
    }

    @Test public void importsAllSetsAndRejectsBadArchives() throws Exception {
        File dir = tmp.newFolder("fixtures");
        CRC32 crc = new CRC32();
        crc.update(42);
        for (String id : Sets.ids) {
            String name = id + ".zip", table = id + " example.bin " + Long.toHexString(crc.getValue()) + "\n";
            byte[] data = archive(42);
            assertEquals("Imported", install(dir, name.toUpperCase(Locale.ROOT), data, table));
            assertTrue(install(dir, name, data, table + id + " other.bin 00000000\n").contains("other.bin"));
            for (byte[] bad : new byte[][]{archive(7), new byte[0]}) {
                assertThrows(IOException.class, () -> install(dir, name, bad, table));
            }
            File file = new File(dir, name);
            assertArrayEquals(data, Files.readAllBytes(file.toPath()));
            Files.delete(file.toPath());
        }
        String[] left = dir.list();
        assertNotNull(left);
        assertEquals("temporary files were left behind", 0, left.length);
    }

    @Test public void rejectsUnknownAndTraversalNames() {
        assertEquals(-1, Sets.index("../roadedge.zip"));
        assertEquals(-1, Sets.index("unknown.zip"));
        assertEquals(1, Sets.index("ROADEDGE.ZIP"));
    }
}
