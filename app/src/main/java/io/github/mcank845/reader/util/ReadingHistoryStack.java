package io.github.mcank845.reader.util;

import java.util.ArrayDeque;

/**
 * 1.11.0 Small bounded jump history (capacity 5–10, default 8) used by the reader
 * "回到上次位置" accidental-touch rollback. Only stores chapter/page + character offset;
 * entries are pushed right before an explicit cross-chapter / seek-bar jump.
 */
public final class ReadingHistoryStack {
    public static final int DEFAULT_CAPACITY = 8;

    public static final class Position {
        public final int chapter;
        public final int offset;

        public Position(int chapter, int offset) {
            this.chapter = Math.max(0, chapter);
            this.offset = Math.max(0, offset);
        }

        public boolean sameAs(int otherChapter, int otherOffset) {
            return chapter == otherChapter && offset == otherOffset;
        }
    }

    private final ArrayDeque<Position> stack = new ArrayDeque<>();
    private final int capacity;

    public ReadingHistoryStack() {
        this(DEFAULT_CAPACITY);
    }

    public ReadingHistoryStack(int capacity) {
        this.capacity = Math.max(1, Math.min(10, capacity));
    }

    public void push(int chapter, int offset) {
        Position pos = new Position(chapter, offset);
        Position top = stack.peekFirst();
        if (top != null && top.sameAs(pos.chapter, pos.offset)) return;
        stack.addFirst(pos);
        while (stack.size() > capacity) {
            stack.pollLast();
        }
    }

    public Position pop() {
        return stack.pollFirst();
    }

    public boolean isEmpty() {
        return stack.isEmpty();
    }

    public int size() {
        return stack.size();
    }

    public void clear() {
        stack.clear();
    }

    public int capacity() {
        return capacity;
    }
}