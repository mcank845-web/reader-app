package io.github.mcank845.reader;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import io.github.mcank845.reader.util.ExportHelper;

import static org.junit.Assert.assertEquals;

public class Reader120Test {
    @Test
    public void resolvesUniqueExportFileNamesWithoutOverwriting() {
        Set<String> existing = new HashSet<>(Arrays.asList("mybook.txt", "mybook (1).txt"));
        assertEquals("MyBook (2).txt", ExportHelper.resolveUniqueFileName(existing, "MyBook", "txt"));
        assertEquals("Other.epub", ExportHelper.resolveUniqueFileName(existing, "Other", "epub"));
        assertEquals("First.pdf", ExportHelper.resolveUniqueFileName(Collections.emptySet(), "First", "pdf"));
    }

    @Test
    public void sanitizesInvalidFilenameChars() {
        assertEquals("A_B_C_D", ExportHelper.sanitizeFileName("A/B:C*D..."));
    }
}
