package io.github.mcank845.reader.ui;

import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.mcank845.reader.R;
import io.github.mcank845.reader.data.BookDatabaseHelper;
import io.github.mcank845.reader.data.BookRecord;
import io.github.mcank845.reader.data.ReadingSessionRecord;
import io.github.mcank845.reader.data.ReadingStats;
import io.github.mcank845.reader.data.ReadingStatsCalculator;
import io.github.mcank845.reader.ui.widget.ProportionBarView;
import io.github.mcank845.reader.ui.widget.ReadingBarChartView;
import io.github.mcank845.reader.ui.widget.ReadingHourDialView;
import io.github.mcank845.reader.util.ReadingFormat;
import io.github.mcank845.reader.util.SystemBarsHelper;

/**
 * Reading statistics screen (1.8.0). Every number shown here is computed from real
 * reading_sessions rows recorded by ReadingStatsTracker; empty state shows real zeros
 * and an explicit hint instead of placeholder data.
 *
 * Tabs: 总览 / 节律 / 书籍 / 里程碑
 */
public class ReadingStatsActivity extends AppCompatActivity {
    private static final int TAB_OVERVIEW = 0;
    private static final int TAB_RHYTHM = 1;
    private static final int TAB_BOOKS = 2;
    private static final int TAB_MILESTONES = 3;
    private static final int TIMELINE_LIMIT = 30;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private BookDatabaseHelper db;

    private ScrollView scrollView;
    private View[] tabContainers;
    private ImageView[] tabIcons;
    private TextView[] tabLabels;
    private View[] tabIndicators;
    private View[] panels;

    private int activeTab = TAB_OVERVIEW;
    private boolean showSevenDays = true;
    private ReadingStats stats;

    private int colorAccent;
    private int colorPrimary;
    private int colorSecondary;
    private int colorMuted;
    private int colorDivider;
    private int colorOnAccent;

    // Overview views
    private TextView tvTotalDuration;
    private TextView tvTotalSub;
    private TextView tvStreakDays;
    private TextView tvStreakSub;
    private TextView tvBooksRead;
    private TextView tvBooksReadSub;
    private TextView tvWeekValue;
    private TextView tvMonthValue;
    private TextView tvYearValue;
    private ProportionBarView barWeek;
    private ProportionBarView barMonth;
    private ProportionBarView barYear;
    private TextView tvSumBooks;
    private TextView tvSumPages;
    private TextView tvSumChars;
    private TextView tvSumSessions;
    private TextView tvOverviewEmpty;

    // Rhythm views
    private TextView btnRange7;
    private TextView btnRange30;
    private TextView tvRangeSummary;
    private ReadingBarChartView chartDaily;
    private ReadingHourDialView dialHours;
    private TextView tvNightRatio;
    private TextView tvNightDetail;
    private TextView tvPeakHour;
    private LinearLayout sessionBucketsContainer;
    private TextView tvSessionFooter;

    // Books views
    private TextView tvBooksSummary;
    private LinearLayout bookRankContainer;
    private TextView tvBooksEmpty;

    // Milestones views
    private TextView tvMilestoneSummary;
    private LinearLayout milestoneContainer;
    private TextView tvTimelineSummary;
    private LinearLayout timelineContainer;
    private TextView tvTimelineEmpty;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        SystemBarsHelper.applyAppThemeSystemBars(this);
        setContentView(R.layout.activity_reading_stats);
        db = BookDatabaseHelper.getInstance(getApplicationContext());

        colorAccent = ContextCompat.getColor(this, R.color.archive_accent);
        colorPrimary = ContextCompat.getColor(this, R.color.archive_text_primary);
        colorSecondary = ContextCompat.getColor(this, R.color.archive_text_secondary);
        colorMuted = ContextCompat.getColor(this, R.color.archive_text_muted);
        colorDivider = ContextCompat.getColor(this, R.color.archive_divider);
        colorOnAccent = ContextCompat.getColor(this, R.color.archive_stats_on_accent);

        View root = findViewById(R.id.root);
        View header = findViewById(R.id.stats_header);
        View bottomWrapper = findViewById(R.id.stats_bottom_wrapper);
        SystemBarsHelper.applyStandardInsets(root, header, bottomWrapper);

        scrollView = findViewById(R.id.stats_scroll);
        findViewById(R.id.btn_stats_back).setOnClickListener(v -> finish());

        bindTabBar();
        bindViews();

        findViewById(R.id.btn_range_7).setOnClickListener(v -> selectRange(true));
        findViewById(R.id.btn_range_30).setOnClickListener(v -> selectRange(false));

        selectTab(TAB_OVERVIEW);
        selectRange(true);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStats();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
    }

    private void bindTabBar() {
        tabContainers = new View[]{
                findViewById(R.id.tab_overview),
                findViewById(R.id.tab_rhythm),
                findViewById(R.id.tab_books),
                findViewById(R.id.tab_milestones)
        };
        tabIcons = new ImageView[]{
                findViewById(R.id.iv_tab_overview),
                findViewById(R.id.iv_tab_rhythm),
                findViewById(R.id.iv_tab_books),
                findViewById(R.id.iv_tab_milestones)
        };
        tabLabels = new TextView[]{
                findViewById(R.id.tv_tab_overview),
                findViewById(R.id.tv_tab_rhythm),
                findViewById(R.id.tv_tab_books),
                findViewById(R.id.tv_tab_milestones)
        };
        tabIndicators = new View[]{
                findViewById(R.id.ind_tab_overview),
                findViewById(R.id.ind_tab_rhythm),
                findViewById(R.id.ind_tab_books),
                findViewById(R.id.ind_tab_milestones)
        };
        panels = new View[]{
                findViewById(R.id.panel_overview),
                findViewById(R.id.panel_rhythm),
                findViewById(R.id.panel_books),
                findViewById(R.id.panel_milestones)
        };
        for (int i = 0; i < tabContainers.length; i++) {
            final int index = i;
            tabContainers[i].setOnClickListener(v -> selectTab(index));
        }
    }

    private void bindViews() {
        tvTotalDuration = findViewById(R.id.tv_total_duration);
        tvTotalSub = findViewById(R.id.tv_total_sub);
        tvStreakDays = findViewById(R.id.tv_streak_days);
        tvStreakSub = findViewById(R.id.tv_streak_sub);
        tvBooksRead = findViewById(R.id.tv_books_read);
        tvBooksReadSub = findViewById(R.id.tv_books_read_sub);
        tvWeekValue = findViewById(R.id.tv_week_value);
        tvMonthValue = findViewById(R.id.tv_month_value);
        tvYearValue = findViewById(R.id.tv_year_value);
        barWeek = findViewById(R.id.bar_week);
        barMonth = findViewById(R.id.bar_month);
        barYear = findViewById(R.id.bar_year);
        tvSumBooks = findViewById(R.id.tv_sum_books);
        tvSumPages = findViewById(R.id.tv_sum_pages);
        tvSumChars = findViewById(R.id.tv_sum_chars);
        tvSumSessions = findViewById(R.id.tv_sum_sessions);
        tvOverviewEmpty = findViewById(R.id.tv_overview_empty);

        btnRange7 = findViewById(R.id.btn_range_7);
        btnRange30 = findViewById(R.id.btn_range_30);
        tvRangeSummary = findViewById(R.id.tv_range_summary);
        chartDaily = findViewById(R.id.chart_daily);
        dialHours = findViewById(R.id.dial_hours);
        tvNightRatio = findViewById(R.id.tv_night_ratio);
        tvNightDetail = findViewById(R.id.tv_night_detail);
        tvPeakHour = findViewById(R.id.tv_peak_hour);
        sessionBucketsContainer = findViewById(R.id.session_buckets_container);
        tvSessionFooter = findViewById(R.id.tv_session_footer);

        tvBooksSummary = findViewById(R.id.tv_books_summary);
        bookRankContainer = findViewById(R.id.book_rank_container);
        tvBooksEmpty = findViewById(R.id.tv_books_empty);

        tvMilestoneSummary = findViewById(R.id.tv_milestone_summary);
        milestoneContainer = findViewById(R.id.milestone_container);
        tvTimelineSummary = findViewById(R.id.tv_timeline_summary);
        timelineContainer = findViewById(R.id.timeline_container);
        tvTimelineEmpty = findViewById(R.id.tv_timeline_empty);
    }

    // ---- Data loading ----

    private void refreshStats() {
        executor.execute(() -> {
            ReadingStats computed;
            try {
                List<ReadingSessionRecord> sessions = db.listReadingSessions();
                List<BookRecord> books = db.listBooks();
                computed = ReadingStatsCalculator.compute(sessions, books, System.currentTimeMillis());
            } catch (Throwable t) {
                computed = ReadingStatsCalculator.compute(
                        Collections.<ReadingSessionRecord>emptyList(),
                        Collections.<BookRecord>emptyList(),
                        System.currentTimeMillis());
            }
            final ReadingStats result = computed;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                stats = result;
                renderAll();
            });
        });
    }

    private void renderAll() {
        if (stats == null) return;
        renderOverview();
        renderRhythm();
        renderBooks();
        renderMilestones();
    }

    // ---- Tabs / range toggle ----

    private void selectTab(int tab) {
        activeTab = tab;
        for (int i = 0; i < panels.length; i++) {
            boolean selected = i == tab;
            panels[i].setVisibility(selected ? View.VISIBLE : View.GONE);
            tabIcons[i].setColorFilter(selected ? colorAccent : colorMuted);
            tabLabels[i].setTextColor(selected ? colorPrimary : colorMuted);
            tabLabels[i].setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            tabIndicators[i].setBackgroundColor(selected ? colorAccent : Color.TRANSPARENT);
        }
        if (scrollView != null) scrollView.scrollTo(0, 0);
    }

    private void selectRange(boolean sevenDays) {
        showSevenDays = sevenDays;
        styleRangeButton(btnRange7, sevenDays);
        styleRangeButton(btnRange30, !sevenDays);
        if (stats != null) renderRhythm();
    }

    private void styleRangeButton(TextView button, boolean selected) {
        if (button == null) return;
        button.setBackgroundResource(selected ? R.drawable.bg_stats_segment_selected : R.drawable.bg_stats_segment);
        button.setTextColor(selected ? colorOnAccent : colorSecondary);
        button.setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
    }

    // ---- Overview ----

    private void renderOverview() {
        ReadingStats s = stats;
        tvTotalDuration.setText(ReadingFormat.duration(s.totalDurationMs));
        tvTotalSub.setText("前台阅读 " + ReadingFormat.duration(s.foregroundDurationMs)
                + " · TTS 听书 " + ReadingFormat.duration(s.ttsDurationMs)
                + " · " + s.sessionCount + " 次会话");

        tvStreakDays.setText(s.currentStreakDays + " 天");
        tvStreakSub.setText("最长连续 " + s.longestStreakDays + " 天");

        tvBooksRead.setText(s.bookCountWithRecords + " 本");
        tvBooksReadSub.setText("书架共 " + s.libraryBookCount + " 本");

        tvWeekValue.setText(ReadingFormat.duration(s.weekDurationMs));
        tvMonthValue.setText(ReadingFormat.duration(s.monthDurationMs));
        tvYearValue.setText(ReadingFormat.duration(s.yearDurationMs));
        long maxPeriod = Math.max(s.weekDurationMs, Math.max(s.monthDurationMs, s.yearDurationMs));
        barWeek.setRatioImmediate(maxPeriod > 0L ? (float) s.weekDurationMs / (float) maxPeriod : 0f);
        barMonth.setRatioImmediate(maxPeriod > 0L ? (float) s.monthDurationMs / (float) maxPeriod : 0f);
        barYear.setRatioImmediate(maxPeriod > 0L ? (float) s.yearDurationMs / (float) maxPeriod : 0f);

        tvSumBooks.setText(s.bookCountWithRecords + " 本");
        tvSumPages.setText(ReadingFormat.count(s.totalPages) + " 页");
        tvSumChars.setText(ReadingFormat.chars(s.totalChars));
        tvSumSessions.setText(s.sessionCount + " 次");

        tvOverviewEmpty.setVisibility(s.hasAnyRecord() ? View.GONE : View.VISIBLE);
    }

    // ---- Rhythm ----

    private void renderRhythm() {
        ReadingStats s = stats;
        LocalDate today = s.today != null ? s.today : LocalDate.now();
        int days = showSevenDays ? 7 : 30;
        long[] daily = showSevenDays ? s.dailyDurations7 : s.dailyDurations30;
        String[] labels = new String[days];
        LocalDate start = today.minusDays(days - 1);
        if (showSevenDays) {
            for (int i = 0; i < 7; i++) {
                labels[i] = i == 6 ? "今天" : ReadingFormat.monthDayDot(start.plusDays(i));
            }
        } else {
            for (int i = 0; i < 30; i++) {
                if (i == 0 || i == 10 || i == 20) {
                    labels[i] = ReadingFormat.monthDayDot(start.plusDays(i));
                } else if (i == 29) {
                    labels[i] = "今天";
                } else {
                    labels[i] = "";
                }
            }
        }
        int accentIndex = days - 1;
        chartDaily.setData(daily, labels, accentIndex);

        long rangeSum = 0L;
        for (long v : daily) rangeSum += v;
        long avg = Math.round((double) rangeSum / (double) days);
        String rangeLabel = showSevenDays ? "近 7 天" : "近 30 天";
        tvRangeSummary.setText(rangeLabel + "（" + ReadingFormat.monthDayDot(start) + "–"
                + ReadingFormat.monthDayDot(today) + "）合计 " + ReadingFormat.duration(rangeSum)
                + " · 日均 " + ReadingFormat.duration(avg));

        dialHours.setData(s.hourDurationsMs);
        tvNightRatio.setText(ReadingFormat.percent(s.nightRatio));
        tvNightDetail.setText(ReadingFormat.duration(s.nightDurationMs) + " / "
                + ReadingFormat.duration(s.totalDurationMs));
        if (s.peakHour >= 0) {
            tvPeakHour.setText(ReadingFormat.hourRange(s.peakHour) + " · " + ReadingFormat.duration(s.peakHourMs));
        } else {
            tvPeakHour.setText("暂无记录");
        }

        sessionBucketsContainer.removeAllViews();
        int totalSessions = s.sessionCount;
        for (int i = 0; i < ReadingStats.SESSION_BUCKET_LABELS.length; i++) {
            int count = i < s.sessionBucketCounts.length ? s.sessionBucketCounts[i] : 0;
            float ratio = totalSessions > 0 ? (float) count / (float) totalSessions : 0f;
            sessionBucketsContainer.addView(buildBucketRow(i, ReadingStats.SESSION_BUCKET_LABELS[i], count, ratio));
        }
        if (totalSessions > 0) {
            tvSessionFooter.setText("共 " + totalSessions + " 次阅读会话 · 最长单次 "
                    + ReadingFormat.duration(s.maxSessionMs));
        } else {
            tvSessionFooter.setText("尚无阅读会话记录");
        }
    }

    private View buildBucketRow(int index, String label, int count, float ratio) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        if (index > 0) rowLp.topMargin = dp(12);
        row.setLayoutParams(rowLp);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvLabel = new TextView(this);
        tvLabel.setText(label);
        tvLabel.setTextColor(colorSecondary);
        tvLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        head.addView(tvLabel, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvCount = new TextView(this);
        tvCount.setText(count + " 次 · " + ReadingFormat.percent(ratio));
        tvCount.setTextColor(count > 0 ? colorPrimary : colorMuted);
        tvCount.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        head.addView(tvCount, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        row.addView(head);

        ProportionBarView bar = new ProportionBarView(this);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(6));
        barLp.topMargin = dp(6);
        bar.setLayoutParams(barLp);
        bar.setRatioImmediate(ratio);
        row.addView(bar);
        return row;
    }

    // ---- Books ----

    private void renderBooks() {
        ReadingStats s = stats;
        List<ReadingStats.BookContribution> list = s.bookContributions;
        tvBooksSummary.setText(s.bookCountWithRecords + " 本有阅读记录 · 累计 "
                + ReadingFormat.duration(s.totalDurationMs));
        bookRankContainer.removeAllViews();
        if (list.isEmpty()) {
            tvBooksEmpty.setVisibility(View.VISIBLE);
            return;
        }
        tvBooksEmpty.setVisibility(View.GONE);
        for (int i = 0; i < list.size(); i++) {
            bookRankContainer.addView(buildBookRow(i, list.get(i), i < list.size() - 1));
        }
    }

    private View buildBookRow(int index, ReadingStats.BookContribution bc, boolean showDivider) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(0, dp(14), 0, dp(10));
        root.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvRank = new TextView(this);
        tvRank.setText(String.format(Locale.US, "%02d", index + 1));
        tvRank.setTextColor(colorAccent);
        tvRank.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tvRank.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(tvRank, new LinearLayout.LayoutParams(dp(30), LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView tvTitle = new TextView(this);
        tvTitle.setText(bc.title);
        tvTitle.setTextColor(colorPrimary);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        tvTitle.setSingleLine(true);
        tvTitle.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(tvTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvDuration = new TextView(this);
        tvDuration.setText(ReadingFormat.duration(bc.durationMs));
        tvDuration.setTextColor(colorPrimary);
        tvDuration.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tvDuration.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams durLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        durLp.leftMargin = dp(8);
        top.addView(tvDuration, durLp);
        root.addView(top);

        StringBuilder meta = new StringBuilder();
        meta.append("占比 ").append(ReadingFormat.percent(bc.ratio))
                .append(" · ").append(bc.sessionCount).append(" 次阅读")
                .append(" · 翻页 ").append(bc.pagesRead).append(" 页");
        if (bc.charsRead > 0L) {
            meta.append(" · ").append(ReadingFormat.chars(bc.charsRead));
        }
        TextView tvMeta = new TextView(this);
        tvMeta.setText(meta.toString());
        tvMeta.setTextColor(colorMuted);
        tvMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        LinearLayout.LayoutParams metaLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        metaLp.leftMargin = dp(30);
        metaLp.topMargin = dp(3);
        root.addView(tvMeta, metaLp);

        ProportionBarView bar = new ProportionBarView(this);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(6));
        barLp.leftMargin = dp(30);
        barLp.topMargin = dp(8);
        bar.setLayoutParams(barLp);
        bar.setRatioImmediate(bc.ratio);
        root.addView(bar);

        if (showDivider) {
            View divider = new View(this);
            divider.setBackgroundColor(colorDivider);
            root.addView(divider, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.75f))));
        }
        return root;
    }

    // ---- Milestones & timeline ----

    private void renderMilestones() {
        ReadingStats s = stats;
        milestoneContainer.removeAllViews();
        int achievedCount = 0;
        for (int i = 0; i < s.milestones.size(); i++) {
            ReadingStats.Milestone m = s.milestones.get(i);
            if (m.achieved) achievedCount++;
            milestoneContainer.addView(buildMilestoneRow(i, m));
        }
        tvMilestoneSummary.setText("已达成 " + achievedCount + " / " + s.milestones.size());

        timelineContainer.removeAllViews();
        int total = s.timeline.size();
        if (total == 0) {
            tvTimelineSummary.setText("共 0 条记录");
            tvTimelineEmpty.setVisibility(View.VISIBLE);
            return;
        }
        tvTimelineEmpty.setVisibility(View.GONE);
        int limit = Math.min(TIMELINE_LIMIT, total);
        if (total > TIMELINE_LIMIT) {
            tvTimelineSummary.setText("共 " + total + " 条 · 展示最近 " + TIMELINE_LIMIT + " 条");
        } else {
            tvTimelineSummary.setText("共 " + total + " 条记录");
        }
        for (int i = 0; i < limit; i++) {
            timelineContainer.addView(buildTimelineRow(s.timeline.get(i)));
        }
    }

    private View buildMilestoneRow(int index, ReadingStats.Milestone m) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rootLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rootLp.topMargin = index == 0 ? dp(12) : dp(16);
        root.setLayoutParams(rootLp);

        ImageView icon = new ImageView(this);
        icon.setImageResource(m.achieved ? R.drawable.ic_check_circle : R.drawable.ic_circle_outline);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(22), dp(22));
        iconLp.topMargin = dp(1);
        root.addView(icon, iconLp);

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        bodyLp.leftMargin = dp(10);
        root.addView(body, bodyLp);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(m.title);
        tvTitle.setTextColor(m.achieved ? colorPrimary : colorSecondary);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        if (m.achieved) tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        head.addView(tvTitle, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvStatus = new TextView(this);
        tvStatus.setText(m.progressText);
        tvStatus.setTextColor(m.achieved ? colorAccent : colorMuted);
        tvStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        statusLp.leftMargin = dp(8);
        head.addView(tvStatus, statusLp);
        body.addView(head);

        TextView tvDesc = new TextView(this);
        tvDesc.setText(m.description);
        tvDesc.setTextColor(colorMuted);
        tvDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        LinearLayout.LayoutParams descLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        descLp.topMargin = dp(2);
        body.addView(tvDesc, descLp);

        ProportionBarView bar = new ProportionBarView(this);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(4));
        barLp.topMargin = dp(7);
        bar.setLayoutParams(barLp);
        bar.setFillColor(m.achieved ? colorAccent : colorSecondary);
        bar.setRatioImmediate(m.achieved ? 1f : m.progress);
        body.addView(bar);
        return root;
    }

    private View buildTimelineRow(ReadingStats.TimelineEntry e) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(14);
        row.setLayoutParams(rowLp);

        LocalDate date = Instant.ofEpochMilli(e.startAt).atZone(ZoneId.systemDefault()).toLocalDate();
        LocalDate today = stats != null && stats.today != null ? stats.today : LocalDate.now();
        String dateText = date.getYear() == today.getYear()
                ? ReadingFormat.monthDayDot(date) : ReadingFormat.dateDot(date);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        row.addView(left, new LinearLayout.LayoutParams(dp(56), LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView tvDate = new TextView(this);
        tvDate.setText(dateText);
        tvDate.setTextColor(colorPrimary);
        tvDate.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tvDate.setTypeface(Typeface.DEFAULT_BOLD);
        left.addView(tvDate);

        TextView tvTime = new TextView(this);
        tvTime.setText(ReadingFormat.clockHm(e.startAt));
        tvTime.setTextColor(colorMuted);
        tvTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        LinearLayout.LayoutParams timeLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        timeLp.topMargin = dp(2);
        left.addView(tvTime, timeLp);

        TextView tvDot = new TextView(this);
        tvDot.setText("●");
        tvDot.setTextColor(colorAccent);
        tvDot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dotLp.leftMargin = dp(2);
        dotLp.rightMargin = dp(8);
        dotLp.topMargin = dp(8);
        row.addView(tvDot, dotLp);

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        row.addView(right, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvTitle = new TextView(this);
        tvTitle.setText("《" + e.bookTitle + "》");
        tvTitle.setTextColor(colorPrimary);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tvTitle.setSingleLine(true);
        tvTitle.setEllipsize(TextUtils.TruncateAt.END);
        right.addView(tvTitle);

        StringBuilder meta = new StringBuilder();
        meta.append(ReadingSessionRecord.SOURCE_TTS.equals(e.source) ? "TTS 听书 " : "前台阅读 ")
                .append(ReadingFormat.duration(e.durationMs))
                .append(" · 翻页 ").append(e.pagesRead).append(" 页");
        if (e.charsRead > 0) {
            meta.append(" · ").append(ReadingFormat.chars(e.charsRead));
        }
        TextView tvMeta = new TextView(this);
        tvMeta.setText(meta.toString());
        tvMeta.setTextColor(colorSecondary);
        tvMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        LinearLayout.LayoutParams metaLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        metaLp.topMargin = dp(2);
        right.addView(tvMeta, metaLp);
        return row;
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}