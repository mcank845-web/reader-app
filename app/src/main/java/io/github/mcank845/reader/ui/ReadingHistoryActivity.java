package io.github.mcank845.reader.ui;

import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.mcank845.reader.R;
import io.github.mcank845.reader.data.BookDatabaseHelper;
import io.github.mcank845.reader.data.BookRecord;
import io.github.mcank845.reader.data.ReadingSessionRecord;
import io.github.mcank845.reader.util.SystemBarsHelper;

/**
 * 1.11.0 Reading history timeline: "最近读了什么", built from real reading_sessions rows
 * recorded by ReadingStatsTracker (TXT / EPUB / PDF foreground reading + TTS playback).
 * Sessions are grouped by local date in reverse chronological order; tapping a row opens
 * the book detail page for that book.
 */
public class ReadingHistoryActivity extends AppCompatActivity {
    private static final int MAX_ROWS = 300;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final DateTimeFormatter timeFmt = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault());
    private static final String[] WEEKDAYS = {"周一", "周二", "周三", "周四", "周五", "周六", "周日"};

    private BookDatabaseHelper db;
    private TextView tvSummary;
    private LinearLayout timelineContainer;
    private int colorAccent;
    private int colorPrimary;
    private int colorSecondary;
    private int colorMuted;
    private int colorDivider;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        SystemBarsHelper.applyAppThemeSystemBars(this);
        setContentView(R.layout.activity_reading_history);
        db = BookDatabaseHelper.getInstance(getApplicationContext());

        colorAccent = ContextCompat.getColor(this, R.color.archive_accent);
        colorPrimary = ContextCompat.getColor(this, R.color.archive_text_primary);
        colorSecondary = ContextCompat.getColor(this, R.color.archive_text_secondary);
        colorMuted = ContextCompat.getColor(this, R.color.archive_text_muted);
        colorDivider = ContextCompat.getColor(this, R.color.archive_divider);

        View root = findViewById(R.id.root);
        View toolbar = findViewById(R.id.toolbar);
        ScrollView scrollView = findViewById(R.id.scroll_view);
        SystemBarsHelper.applyStandardInsets(root, toolbar, scrollView);

        if (toolbar instanceof com.google.android.material.appbar.MaterialToolbar) {
            ((com.google.android.material.appbar.MaterialToolbar) toolbar)
                    .setNavigationOnClickListener(v -> finish());
        }
        tvSummary = findViewById(R.id.tv_history_summary);
        timelineContainer = findViewById(R.id.ll_history_timeline);
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadHistory();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mainHandler.removeCallbacksAndMessages(null);
        executor.shutdownNow();
    }

    private void loadHistory() {
        executor.execute(() -> {
            List<ReadingSessionRecord> sessions;
            Map<Long, BookRecord> books = new HashMap<>();
            try {
                sessions = db.listReadingSessions();
                for (BookRecord b : db.listBooks()) {
                    books.put(b.id, b);
                }
            } catch (Throwable t) {
                sessions = new ArrayList<>();
            }
            final List<ReadingSessionRecord> snapshot = new ArrayList<>(sessions);
            final Map<Long, BookRecord> booksSnapshot = books;
            if (isFinishing() || isDestroyed()) return;
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                renderHistory(snapshot, booksSnapshot);
            });
        });
    }

    private void renderHistory(List<ReadingSessionRecord> allSessions, Map<Long, BookRecord> books) {
        timelineContainer.removeAllViews();
        if (allSessions.isEmpty()) {
            tvSummary.setText("还没有阅读记录");
            timelineContainer.addView(buildEmptyView("开始读一本书，离开阅读页后这里会出现时间线记录。"));
            return;
        }

        long totalMs = 0L;
        java.util.Set<Long> bookIds = new java.util.HashSet<>();
        for (ReadingSessionRecord s : allSessions) {
            totalMs += s.durationMs;
            bookIds.add(s.bookId);
        }
        tvSummary.setText("共 " + allSessions.size() + " 次阅读 · 累计 " + formatTotalDuration(totalMs)
                + " · 涉及 " + bookIds.size() + " 本书");
        if (allSessions.size() > MAX_ROWS) {
            tvSummary.append(" · 仅显示最近 " + MAX_ROWS + " 条");
        }

        // Sort newest first, then group by local date key.
        List<ReadingSessionRecord> sorted = new ArrayList<>(allSessions);
        sorted.sort((a, b) -> {
            int c = Long.compare(b.startAt, a.startAt);
            return c != 0 ? c : Long.compare(b.id, a.id);
        });
        LinkedHashMap<String, List<ReadingSessionRecord>> groups = new LinkedHashMap<>();
        int count = 0;
        for (ReadingSessionRecord s : sorted) {
            if (count >= MAX_ROWS) break;
            String key = dateKeyOf(s);
            List<ReadingSessionRecord> list = groups.get(key);
            if (list == null) {
                list = new ArrayList<>();
                groups.put(key, list);
            }
            list.add(s);
            count++;
        }

        boolean firstGroup = true;
        for (Map.Entry<String, List<ReadingSessionRecord>> entry : groups.entrySet()) {
            TextView header = new TextView(this);
            header.setText(formatDateHeader(entry.getKey()));
            header.setTextColor(colorAccent);
            header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            header.setTypeface(Typeface.DEFAULT_BOLD);
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            hlp.topMargin = dp(firstGroup ? 2 : 16);
            hlp.bottomMargin = dp(8);
            hlp.leftMargin = dp(4);
            header.setLayoutParams(hlp);
            timelineContainer.addView(header);
            firstGroup = false;

            for (ReadingSessionRecord s : entry.getValue()) {
                timelineContainer.addView(buildSessionRow(s, books.get(s.bookId), bookIds));
            }
        }
    }

    private View buildEmptyView(String message) {
        TextView tv = new TextView(this);
        tv.setText(message);
        tv.setTextColor(colorSecondary);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tv.setLineSpacing(dp(2), 1f);
        tv.setGravity(Gravity.CENTER);
        int pad = dp(28);
        tv.setPadding(pad, pad, pad, pad);
        return tv;
    }

    private View buildSessionRow(ReadingSessionRecord s, BookRecord book, java.util.Set<Long> allBookIds) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.bottomMargin = dp(8);
        row.setLayoutParams(rlp);

        // Left timeline rail: dot + thin connecting line below.
        LinearLayout rail = new LinearLayout(this);
        rail.setOrientation(LinearLayout.VERTICAL);
        rail.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams railLp = new LinearLayout.LayoutParams(dp(20), LinearLayout.LayoutParams.MATCH_PARENT);
        row.addView(rail, railLp);

        View dot = new View(this);
        android.graphics.drawable.GradientDrawable dotBg = new android.graphics.drawable.GradientDrawable();
        dotBg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        dotBg.setColor(colorAccent);
        dot.setBackground(dotBg);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(9), dp(9));
        dotLp.topMargin = dp(16);
        rail.addView(dot, dotLp);

        View line = new View(this);
        line.setBackgroundColor(colorDivider);
        LinearLayout.LayoutParams lineLp = new LinearLayout.LayoutParams(dp(1.5f), 0, 1f);
        lineLp.topMargin = dp(4);
        rail.addView(line, lineLp);

        // Right card.
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_archive_card);
        TypedValue out = new TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground, out, true)) {
            Drawable ripple = ContextCompat.getDrawable(this, out.resourceId);
            if (ripple != null) card.setForeground(ripple);
        }
        card.setClickable(true);
        card.setFocusable(true);
        int pad = dp(12);
        card.setPadding(pad, dp(10), pad, dp(10));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        cardLp.leftMargin = dp(2);
        row.addView(card, cardLp);

        // Top row: time + duration.
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(top, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView tvTime = new TextView(this);
        tvTime.setText(formatTime(s));
        tvTime.setTextColor(colorMuted);
        tvTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        top.addView(tvTime, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvDuration = new TextView(this);
        tvDuration.setText(formatSessionDuration(s.durationMs));
        tvDuration.setTextColor(colorAccent);
        tvDuration.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tvDuration.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(tvDuration, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView tvTitle = new TextView(this);
        tvTitle.setText(book != null ? book.title : "已移出书架的书籍");
        tvTitle.setTextColor(book != null ? colorPrimary : colorMuted);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setMaxLines(2);
        tvTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        titleLp.topMargin = dp(3);
        card.addView(tvTitle, titleLp);

        TextView tvMeta = new TextView(this);
        StringBuilder meta = new StringBuilder();
        if (book != null && book.author != null && !book.author.isEmpty()) {
            meta.append(book.author).append(" · ");
        }
        if (s.charsRead > 0) {
            meta.append("翻页 ").append(s.pagesRead).append(" 次 · 阅读 ")
                    .append(String.format(Locale.getDefault(), "%,d", s.charsRead)).append(" 字");
        } else if (s.pagesRead > 0) {
            meta.append("翻页 ").append(s.pagesRead).append(" 次");
        } else {
            meta.append("短时停留");
        }
        tvMeta.setText(meta.toString());
        tvMeta.setTextColor(colorSecondary);
        tvMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        LinearLayout.LayoutParams metaLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        metaLp.topMargin = dp(3);
        card.addView(tvMeta, metaLp);

        final long bookId = s.bookId;
        final boolean hasBook = book != null;
        card.setOnClickListener(v -> {
            if (hasBook) {
                BookDetailActivity.start(this, bookId);
            } else {
                Toast.makeText(this, "该书已从书架删除", Toast.LENGTH_SHORT).show();
            }
        });
        return row;
    }

    private String dateKeyOf(ReadingSessionRecord s) {
        if (s.dateKey != null && !s.dateKey.isEmpty()) return s.dateKey;
        return Instant.ofEpochMilli(s.startAt).atZone(ZoneId.systemDefault()).toLocalDate().toString();
    }

    private String formatTime(ReadingSessionRecord s) {
        try {
            return Instant.ofEpochMilli(s.startAt).atZone(ZoneId.systemDefault()).format(timeFmt);
        } catch (Throwable t) {
            return String.format(Locale.getDefault(), "%02d:%02d", s.hourOfDay, 0);
        }
    }

    private String formatDateHeader(String dateKey) {
        LocalDate today = LocalDate.now();
        LocalDate date;
        try {
            date = LocalDate.parse(dateKey);
        } catch (Throwable t) {
            return dateKey;
        }
        String weekday = WEEKDAYS[Math.max(0, Math.min(6, date.getDayOfWeek().getValue() - 1))];
        String md = (date.getMonthValue()) + "月" + date.getDayOfMonth() + "日";
        if (date.equals(today)) return "今天 · " + md + " " + weekday;
        if (date.equals(today.minusDays(1))) return "昨天 · " + md + " " + weekday;
        if (date.getYear() == today.getYear()) return md + " " + weekday;
        return date.getYear() + "年" + md + " " + weekday;
    }

    private String formatSessionDuration(long ms) {
        long sec = Math.max(0L, ms / 1000L);
        if (sec < 60L) return "阅读不到 1 分钟";
        long min = sec / 60L;
        if (min < 60L) return "阅读 " + min + " 分钟";
        long h = min / 60L;
        long rem = min % 60L;
        return rem == 0L ? ("阅读 " + h + " 小时") : ("阅读 " + h + " 小时 " + rem + " 分钟");
    }

    private String formatTotalDuration(long ms) {
        long min = Math.max(0L, ms / 60000L);
        if (min < 1L) return "不到 1 分钟";
        if (min < 60L) return min + " 分钟";
        long h = min / 60L;
        long rem = min % 60L;
        return rem == 0L ? (h + " 小时") : (h + " 小时 " + rem + " 分钟");
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}