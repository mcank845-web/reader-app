package io.github.mcank845.reader.ui;

import android.app.Activity;
import android.content.Intent;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.Locale;

import io.github.mcank845.reader.R;
import io.github.mcank845.reader.data.AppPrefs;
import io.github.mcank845.reader.service.TtsPlaybackService;
import io.github.mcank845.reader.util.TtsSplitter;

/**
 * Shared TTS control bar, highlight helper, and auto-page-flip coordinator for TXT & EPUB readers.
 */
public final class ReaderTtsController implements TtsPlaybackService.Listener {
    public interface Host {
        long getTtsBookId();
        int getTtsCurrentChapter();
        int getTtsPageCount();
        int getTtsCurrentPage();
        int getTtsPageStart(int pageIndex);
        int getTtsPageEnd(int pageIndex);
        void jumpToTtsPage(int pageIndex);
        void renderPageForTts();
        void startTtsFromCurrentPage();
        void requestNextChapterForTts(int nextChapterIndex);
    }

    private static final float[] SPEED_STEPS = {0.8f, 1.0f, 1.2f, 1.5f, 1.8f, 2.0f};
    private static final int HIGHLIGHT_COLOR = 0x55E68A5C;

    private final Activity activity;
    private final Host host;
    private final View bar;
    private final TextView tvStatus;
    private final TextView btnPlayPause;
    private final TextView btnSpeed;
    private final TextView btnTimer;
    private TtsPlaybackService.TtsState currentState = TtsPlaybackService.TtsState.inactive();

    public ReaderTtsController(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
        this.bar = activity.findViewById(R.id.tts_control_bar);
        this.tvStatus = activity.findViewById(R.id.tv_tts_status);
        this.btnPlayPause = activity.findViewById(R.id.btn_tts_play_pause);
        this.btnSpeed = activity.findViewById(R.id.btn_tts_speed);
        this.btnTimer = activity.findViewById(R.id.btn_tts_timer);

        activity.findViewById(R.id.btn_tts_prev).setOnClickListener(v -> TtsPlaybackService.prevSegment());
        btnPlayPause.setOnClickListener(v -> TtsPlaybackService.togglePlayPause());
        activity.findViewById(R.id.btn_tts_next).setOnClickListener(v -> TtsPlaybackService.nextSegment());
        btnSpeed.setOnClickListener(v -> cycleSpeed());
        btnTimer.setOnClickListener(v -> TtsPlaybackService.cycleTimer());
        activity.findViewById(R.id.btn_tts_stop).setOnClickListener(v -> TtsPlaybackService.stop(activity));
    }

    public void attach() {
        TtsPlaybackService.setListener(this);
    }

    public void detach() {
        TtsPlaybackService.setListener(null);
    }

    /** 1.11.0: true while this book's TTS session is active (playing or paused); volume keys pass through. */
    public boolean isTtsActive() {
        return currentState != null && currentState.active && currentState.bookId == host.getTtsBookId();
    }

    public void triggerStart() {
        boolean systemEngine = AppPrefs.TTS_ENGINE_SYSTEM.equals(AppPrefs.getTtsEngine(activity));
        String baseUrl = AppPrefs.getTtsBaseUrl(activity);
        if (!systemEngine && (baseUrl == null || baseUrl.trim().isEmpty())) {
            // 1.10.0: no endpoint/key configured -> let the service transparently use system TTS.
            Toast.makeText(activity, "未配置语音接口，将使用系统 TTS 朗读", Toast.LENGTH_SHORT).show();
        }
        host.startTtsFromCurrentPage();
    }

    public CharSequence applyHighlight(CharSequence pageText, int pageStart, int pageEnd) {
        if (pageText == null || pageText.length() == 0) return pageText;
        if (!currentState.active
                || currentState.bookId != host.getTtsBookId()
                || currentState.chapterIndex != host.getTtsCurrentChapter()
                || currentState.segStart < 0) {
            return pageText;
        }
        int overlapStart = Math.max(pageStart, currentState.segStart) - pageStart;
        int overlapEnd = Math.min(pageEnd, currentState.segEnd) - pageStart;
        if (overlapEnd <= overlapStart || overlapStart < 0 || overlapEnd > pageText.length()) {
            return pageText;
        }
        android.text.SpannableStringBuilder ss = new android.text.SpannableStringBuilder(pageText);
        ss.setSpan(new BackgroundColorSpan(HIGHLIGHT_COLOR), overlapStart, overlapEnd,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return ss;
    }

    @Override
    public void onTtsStateChanged(TtsPlaybackService.TtsState state) {
        currentState = state;
        boolean forThisBook = state.active && state.bookId == host.getTtsBookId();
        bar.setVisibility(forThisBook ? View.VISIBLE : View.GONE);
        if (!forThisBook) {
            host.renderPageForTts();
            return;
        }

        btnPlayPause.setText(state.playing ? "暂停" : "播放");
        btnSpeed.setText(String.format(Locale.US, "%.1fx", state.speed));
        btnTimer.setText(formatTimerLabel(state));
        if (state.errorMsg != null && !state.errorMsg.isEmpty()) {
            tvStatus.setText("错误：" + state.errorMsg);
        } else if (state.loading) {
            tvStatus.setText("正在合成语音...");
        } else {
            tvStatus.setText(state.playing ? "正在朗读" : "已暂停");
        }

        if (state.chapterIndex == host.getTtsCurrentChapter() && state.segStart >= 0) {
            int targetPage = findPageForOffset(state.segStart);
            if (targetPage >= 0 && targetPage != host.getTtsCurrentPage()) {
                host.jumpToTtsPage(targetPage);
                return;
            }
        }
        host.renderPageForTts();
    }

    @Override
    public void onRequestNextChapter(long bookId, int finishedChapterIndex) {
        if (bookId == host.getTtsBookId()) {
            host.requestNextChapterForTts(finishedChapterIndex + 1);
        }
    }

    public static void startFromChapter(Activity activity, long bookId, String bookTitle,
                                        int chapterIndex, String chapterTitle,
                                        CharSequence chapterText, int currentPageStartOffset) {
        List<TtsSplitter.Segment> segs = TtsSplitter.split(chapterText);
        if (segs.isEmpty()) {
            Toast.makeText(activity, "当前章节没有可朗读的文本", Toast.LENGTH_SHORT).show();
            return;
        }
        int startIdx = TtsSplitter.findSegmentIndexAtOffset(segs, currentPageStartOffset);
        TtsPlaybackService.startChapter(activity, bookId, bookTitle, chapterIndex, chapterTitle, segs, startIdx);
    }

    /**
     * Starts reading aloud only the selected range of the current chapter (1.10.0 selection menu).
     * Segments keep absolute chapter offsets so the existing highlight/callback logic works.
     */
    public static void startFromSelection(android.content.Context ctx, long bookId, String bookTitle,
                                          int chapterIndex, String chapterTitle,
                                          CharSequence chapterText, int absStart, int absEnd) {
        if (ctx == null || chapterText == null) return;
        int len = chapterText.length();
        int start = Math.max(0, Math.min(absStart, len));
        int end = Math.max(0, Math.min(absEnd, len));
        if (end <= start) {
            Toast.makeText(ctx, "请先选择要朗读的文本", Toast.LENGTH_SHORT).show();
            return;
        }
        CharSequence selected = chapterText.subSequence(start, end);
        List<TtsSplitter.Segment> raw = TtsSplitter.split(selected);
        List<TtsSplitter.Segment> segs = new java.util.ArrayList<>();
        for (TtsSplitter.Segment s : raw) {
            int sStart = Math.max(0, Math.min(start + s.start, len));
            int sEnd = Math.max(0, Math.min(start + s.end, len));
            if (sEnd > sStart) {
                segs.add(new TtsSplitter.Segment(sStart, sEnd, s.text));
            }
        }
        if (segs.isEmpty()) {
            Toast.makeText(ctx, "所选内容没有可朗读的文字", Toast.LENGTH_SHORT).show();
            return;
        }
        TtsPlaybackService.startChapter(ctx, bookId, bookTitle, chapterIndex, chapterTitle, segs, 0);
    }

    private int findPageForOffset(int offset) {
        int count = host.getTtsPageCount();
        for (int i = 0; i < count; i++) {
            int s = host.getTtsPageStart(i);
            int e = host.getTtsPageEnd(i);
            if (offset >= s && offset < e) {
                return i;
            }
        }
        return -1;
    }

    private void cycleSpeed() {
        float cur = currentState.active ? currentState.speed : AppPrefs.getTtsSpeed(activity);
        float next = SPEED_STEPS[0];
        for (int i = 0; i < SPEED_STEPS.length; i++) {
            if (SPEED_STEPS[i] > cur + 0.05f) {
                next = SPEED_STEPS[i];
                break;
            }
        }
        TtsPlaybackService.setSpeed(activity, next);
    }

    private static String formatTimerLabel(TtsPlaybackService.TtsState s) {
        if (s.timerMode == TtsPlaybackService.TIMER_END_OF_CHAPTER) {
            return "本章末";
        }
        if (s.timerMode > 0 && s.timerEndEpochMs > 0) {
            long remMin = Math.max(1L, (s.timerEndEpochMs - System.currentTimeMillis() + 59_999L) / 60_000L);
            return remMin + "分";
        }
        return "定时";
    }
}
