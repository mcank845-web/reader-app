package io.github.mcank845.reader.util;

/**
 * Maps note/bookmark/reading positions across TXT chapter re-splitting by preserving the
 * underlying absolute character offset in the TXT file (1.12.0).
 */
public final class TxtAnchorRemapper {
    public static final class Mapped {
        public final int chapterIndex;
        public final int offset;
        public final long globalOffset;

        public Mapped(int chapterIndex, int offset, long globalOffset) {
            this.chapterIndex = chapterIndex;
            this.offset = offset;
            this.globalOffset = globalOffset;
        }
    }

    private TxtAnchorRemapper() {
    }

    public static Mapped remap(int oldChapterIndex, int oldOffset, TxtEngine.Index oldIndex,
                               TxtEngine.Index newIndex) {
        if (oldIndex == null || newIndex == null || oldIndex.chapters.isEmpty() || newIndex.chapters.isEmpty()) {
            return new Mapped(Math.max(0, oldChapterIndex), Math.max(0, oldOffset), 0L);
        }
        int oc = Math.max(0, Math.min(oldChapterIndex, oldIndex.chapters.size() - 1));
        TxtEngine.Chapter oldCh = oldIndex.chapters.get(oc);
        long oldLen = Math.max(0L, oldCh.endChar - oldCh.startChar);
        long rel = Math.max(0L, Math.min(oldOffset, oldLen));
        long global = Math.max(0L, Math.min(oldIndex.totalChars, oldCh.startChar + rel));
        int nc = chapterIndexForGlobal(newIndex, global);
        TxtEngine.Chapter newCh = newIndex.chapters.get(nc);
        long newLen = Math.max(0L, newCh.endChar - newCh.startChar);
        long newRel = Math.max(0L, Math.min(global - newCh.startChar, newLen));
        return new Mapped(nc, (int) Math.min(Integer.MAX_VALUE, newRel), global);
    }

    public static int chapterIndexForGlobal(TxtEngine.Index index, long globalOffset) {
        if (index == null || index.chapters.isEmpty()) return 0;
        int size = index.chapters.size();
        long g = Math.max(0L, globalOffset);
        for (int i = 0; i < size; i++) {
            TxtEngine.Chapter ch = index.chapters.get(i);
            if (g >= ch.startChar && g < ch.endChar) {
                return i;
            }
        }
        // At EOF (or beyond) -> last chapter.
        return g < index.chapters.get(0).startChar ? 0 : size - 1;
    }

    /** Global offset for a chapter-relative offset (clamped to chapter bounds). */
    public static long toGlobal(TxtEngine.Index index, int chapterIndex, int offset) {
        if (index == null || index.chapters.isEmpty()) return 0L;
        int c = Math.max(0, Math.min(chapterIndex, index.chapters.size() - 1));
        TxtEngine.Chapter ch = index.chapters.get(c);
        long len = Math.max(0L, ch.endChar - ch.startChar);
        long rel = Math.max(0L, Math.min(offset, len));
        return ch.startChar + rel;
    }
}