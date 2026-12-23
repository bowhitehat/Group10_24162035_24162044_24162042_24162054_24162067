package vn.edu.course.helloworld;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Records mono PCM to a WAV file. Pausing preserves the samples already written. */
final class VoiceNoteRecorder {
    private final File file;
    private int sampleRate;
    private AudioRecord device;
    private Thread reader;
    private volatile boolean running;
    private volatile IOException readError;

    VoiceNoteRecorder(File file) { this.file = file; }

    void start() throws IOException {
        sampleRate = 16000;
        try (RandomAccessFile output = new RandomAccessFile(file, "rw")) {
            output.setLength(0);
            output.write(header(sampleRate, 0));
        }
        resume();
    }

    void resume() throws IOException {
        if (readError != null) throw readError;
        if (device != null) throw new IOException("Recording is already active");
        int minimum = AudioRecord.getMinBufferSize(sampleRate,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (minimum <= 0) throw new IOException("Unsupported microphone format");
        int bufferSize = Math.max(minimum * 2, 4096);
        AudioRecord recorder = new AudioRecord(MediaRecorder.AudioSource.MIC, sampleRate,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufferSize);
        if (recorder.getState() != AudioRecord.STATE_INITIALIZED) {
            recorder.release();
            throw new IOException("Cannot initialize microphone");
        }
        try {
            recorder.startRecording();
            if (recorder.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING)
                throw new IOException("Cannot start microphone");
        } catch (RuntimeException | IOException error) {
            recorder.release();
            throw error;
        }
        device = recorder;
        running = true;
        reader = new Thread(() -> {
            byte[] buffer = new byte[bufferSize];
            try (FileOutputStream output = new FileOutputStream(file, true)) {
                while (running) {
                    int count = recorder.read(buffer, 0, buffer.length);
                    if (count > 0) output.write(buffer, 0, count);
                    else if (running) throw new IOException("Microphone read failed: " + count);
                }
            } catch (IOException | RuntimeException error) {
                readError = new IOException("Recording failed", error);
            }
        }, "voice-note-reader");
        reader.start();
    }

    void pause() throws IOException {
        AudioRecord recorder = device;
        if (recorder == null) return;
        running = false;
        try { recorder.stop(); } catch (RuntimeException ignored) { }
        try {
            if (reader != null) reader.join(2000);
            if (reader != null && reader.isAlive()) throw new IOException("Microphone did not stop");
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IOException("Recording interrupted", error);
        } finally {
            recorder.release();
            device = null;
            reader = null;
        }
        if (readError != null) throw readError;
    }

    void finish() throws IOException {
        pause();
        if (readError != null) throw readError;
        long bytes = file.length() - 44;
        if (bytes <= 0 || bytes > Integer.MAX_VALUE - 44) throw new IOException("Invalid recording length");
        try (RandomAccessFile output = new RandomAccessFile(file, "rw")) {
            output.seek(0);
            output.write(header(sampleRate, (int) bytes));
        }
    }

    static byte[] header(int rate, int bytes) {
        ByteBuffer b = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        b.put(new byte[]{'R','I','F','F'}).putInt(36 + bytes);
        b.put(new byte[]{'W','A','V','E','f','m','t',' '}).putInt(16);
        b.putShort((short) 1).putShort((short) 1).putInt(rate).putInt(rate * 2);
        b.putShort((short) 2).putShort((short) 16);
        b.put(new byte[]{'d','a','t','a'}).putInt(bytes);
        return b.array();
    }
}
