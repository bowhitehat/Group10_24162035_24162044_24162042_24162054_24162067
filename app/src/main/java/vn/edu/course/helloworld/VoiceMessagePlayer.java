package vn.edu.course.helloworld;

import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ImageButton;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.util.Locale;
import java.util.Map;

final class VoiceMessagePlayer {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refresh = this::tick;
    private MediaPlayer player;
    private String source;
    private View row;
    private boolean ready;
    private boolean dragging;
    private boolean seeking;

    void bind(View view, String audio, Map<String, String> headers) {
        unbind(view);
        ImageButton button = view.findViewById(R.id.msgPlayBtn);
        SeekBar slider = view.findViewById(R.id.msgAudioSeek);
        TextView time = view.findViewById(R.id.msgAudioDuration);
        reset(view);
        if (audio.equals(source)) {
            if (row != null && row != view) reset(row);
            row = view;
            update();
        }
        button.setOnClickListener(clicked -> toggle(view, audio, headers));
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                if (!fromUser || row != view || !ready) return;
                time.setText(formatTime(value, player.getDuration()));
                if (!dragging) seek(value);
            }

            @Override public void onStartTrackingTouch(SeekBar bar) {
                if (row == view && ready) dragging = true;
            }

            @Override public void onStopTrackingTouch(SeekBar bar) {
                if (row != view || !ready) return;
                dragging = false;
                seek(bar.getProgress());
            }
        });
    }

    void unbind(View view) {
        if (view == null) return;
        if (row == view) {
            row = null;
            dragging = false;
        }
        ImageButton button = view.findViewById(R.id.msgPlayBtn);
        SeekBar slider = view.findViewById(R.id.msgAudioSeek);
        button.setOnClickListener(null);
        slider.setOnSeekBarChangeListener(null);
    }

    private void toggle(View view, String audio, Map<String, String> headers) {
        if (audio.equals(source) && player != null) {
            if (!ready) return;
            if (player.isPlaying()) player.pause();
            else player.start();
            tick();
            return;
        }

        release();
        row = view;
        source = audio;
        player = new MediaPlayer();
        player.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
        player.setOnPreparedListener(current -> {
            if (player != current) return;
            ready = true;
            current.start();
            tick();
        });
        player.setOnCompletionListener(current -> {
            if (player != current) return;
            seek(0);
            tick();
        });
        player.setOnSeekCompleteListener(current -> {
            if (player != current) return;
            seeking = false;
            tick();
        });
        player.setOnErrorListener((current, what, extra) -> {
            if (player == current) fail(view);
            return true;
        });
        try {
            if (headers.isEmpty()) player.setDataSource(audio);
            else player.setDataSource(view.getContext(), Uri.parse(audio), headers);
            player.prepareAsync();
        } catch (IOException | IllegalArgumentException | SecurityException error) {
            fail(view);
        }
    }

    private void seek(int position) {
        seeking = true;
        player.seekTo(position, MediaPlayer.SEEK_CLOSEST);
    }

    private void tick() {
        handler.removeCallbacks(refresh);
        update();
        if (ready && player.isPlaying()) handler.postDelayed(refresh, 200);
    }

    private void update() {
        if (row == null || !ready) return;
        ImageButton button = row.findViewById(R.id.msgPlayBtn);
        SeekBar slider = row.findViewById(R.id.msgAudioSeek);
        TextView time = row.findViewById(R.id.msgAudioDuration);
        boolean playing = player.isPlaying();
        button.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
        button.setContentDescription(button.getResources().getString(playing ? R.string.voice_pause : R.string.voice_play));
        slider.setEnabled(player.getDuration() > 0);
        slider.setMax(Math.max(1, player.getDuration()));
        if (!dragging && !seeking) {
            int position = player.getCurrentPosition();
            slider.setProgress(position);
            time.setText(formatTime(position, player.getDuration()));
        }
    }

    private static String formatTime(int elapsed, int duration) {
        return clock(elapsed) + " / " + clock(duration);
    }

    private static String clock(int millis) {
        int seconds = Math.max(0, millis / 1000);
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    private void fail(View view) {
        release();
        Toast.makeText(view.getContext(), R.string.voice_playback_error, Toast.LENGTH_SHORT).show();
    }

    void release() {
        handler.removeCallbacks(refresh);
        if (player != null) player.release();
        if (row != null) reset(row);
        player = null;
        row = null;
        source = null;
        ready = false;
        dragging = false;
        seeking = false;
    }

    private static void reset(View view) {
        ImageButton button = view.findViewById(R.id.msgPlayBtn);
        button.setImageResource(R.drawable.ic_play);
        button.setContentDescription(button.getResources().getString(R.string.voice_play));
        SeekBar slider = view.findViewById(R.id.msgAudioSeek);
        slider.setProgress(0);
        slider.setEnabled(false);
        ((TextView) view.findViewById(R.id.msgAudioDuration)).setText(R.string.voice_start_time);
    }
}
