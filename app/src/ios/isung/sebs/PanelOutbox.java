// SPDX-License-Identifier: GPL-3.0-or-later

package ios.isung.sebs;

import java.util.ArrayDeque;

/**
 * Priority-ordered outgoing queue and wire framer for PanelLink.
 *
 * Touch, pointer, key, and orientation events are queued ahead of high-rate motion sensor
 * samples, and TIME packets are emitted strictly in wire order when draining so priority
 * reordering can never misassociate a timestamp with the wrong event.
 */
final class PanelOutbox {
    static final int TIME = 0x4D544449;  // 'IDTM'
    static final int TIME_SIZE = 20;
    static final int MAX_SENSOR_BACKLOG = 8;
    private static final int MAX_POOL = 128;

    static final class Event {
        boolean hasTime;
        long nanos;
        int length;
        final byte[] payload = new byte[48];
        byte[] large;
    }

    private final ArrayDeque<Event> inputQueue = new ArrayDeque<>();
    private final ArrayDeque<Event> sensorQueue = new ArrayDeque<>();
    private final ArrayDeque<Event> pool = new ArrayDeque<>(64);
    private long sentTime;

    private Event obtainEvent() {
        Event e = pool.pollLast();
        return e != null ? e : new Event();
    }

    private void recycleEvent(Event e) {
        e.large = null;
        if (pool.size() < MAX_POOL) pool.addLast(e);
    }

    private static void setBytes(Event e, byte[] src) {
        e.length = src.length;
        if (src.length <= e.payload.length) {
            System.arraycopy(src, 0, e.payload, 0, src.length);
            e.large = null;
        } else {
            e.large = src;
        }
    }

    static void putLe32(byte[] b, int off, int v) {
        b[off]     = (byte) v;
        b[off + 1] = (byte) (v >>> 8);
        b[off + 2] = (byte) (v >>> 16);
        b[off + 3] = (byte) (v >>> 24);
    }

    static void putLe64(byte[] b, int off, long v) {
        b[off]     = (byte) v;
        b[off + 1] = (byte) (v >>> 8);
        b[off + 2] = (byte) (v >>> 16);
        b[off + 3] = (byte) (v >>> 24);
        b[off + 4] = (byte) (v >>> 32);
        b[off + 5] = (byte) (v >>> 40);
        b[off + 6] = (byte) (v >>> 48);
        b[off + 7] = (byte) (v >>> 56);
    }

    void enqueueInput(boolean hasTime, long nanos, byte[] payload) {
        Event e = obtainEvent();
        e.hasTime = hasTime;
        e.nanos = nanos;
        setBytes(e, payload);
        inputQueue.addLast(e);
    }

    void enqueueInput20(boolean hasTime, long nanos, int w0, int w1, int w2, int w3, int w4) {
        Event e = obtainEvent();
        e.hasTime = hasTime;
        e.nanos = nanos;
        e.length = 20;
        e.large = null;
        putLe32(e.payload, 0, w0);
        putLe32(e.payload, 4, w1);
        putLe32(e.payload, 8, w2);
        putLe32(e.payload, 12, w3);
        putLe32(e.payload, 16, w4);
        inputQueue.addLast(e);
    }

    void enqueueInput40(boolean hasTime, long nanos,
                        int w0, int w1, int w2, int w3, int w4,
                        int w5, int w6, int w7, int w8, int w9) {
        Event e = obtainEvent();
        e.hasTime = hasTime;
        e.nanos = nanos;
        e.length = 40;
        e.large = null;
        putLe32(e.payload, 0, w0);
        putLe32(e.payload, 4, w1);
        putLe32(e.payload, 8, w2);
        putLe32(e.payload, 12, w3);
        putLe32(e.payload, 16, w4);
        putLe32(e.payload, 20, w5);
        putLe32(e.payload, 24, w6);
        putLe32(e.payload, 28, w7);
        putLe32(e.payload, 32, w8);
        putLe32(e.payload, 36, w9);
        inputQueue.addLast(e);
    }

    boolean enqueueSensor(long nanos, byte[] payload) {
        if (sensorQueue.size() > MAX_SENSOR_BACKLOG) return false;
        Event e = obtainEvent();
        e.hasTime = true;
        e.nanos = nanos;
        setBytes(e, payload);
        sensorQueue.addLast(e);
        return true;
    }

    boolean enqueueSensor20(long nanos, int w0, int w1, int w2, int w3, int w4) {
        if (sensorQueue.size() > MAX_SENSOR_BACKLOG) return false;
        Event e = obtainEvent();
        e.hasTime = true;
        e.nanos = nanos;
        e.length = 20;
        e.large = null;
        putLe32(e.payload, 0, w0);
        putLe32(e.payload, 4, w1);
        putLe32(e.payload, 8, w2);
        putLe32(e.payload, 12, w3);
        putLe32(e.payload, 16, w4);
        sensorQueue.addLast(e);
        return true;
    }

    boolean enqueueDeviceMotion(long nanos, int magic, float[] m) {
        if (sensorQueue.size() > MAX_SENSOR_BACKLOG) return false;
        Event e = obtainEvent();
        e.hasTime = true;
        e.nanos = nanos;
        int n = Math.min(m.length, 10);
        e.length = 8 + n * 4;
        e.large = null;
        putLe32(e.payload, 0, magic);
        for (int i = 0; i < n; i++) {
            putLe32(e.payload, 4 + i * 4, Float.floatToRawIntBits(m[i]));
        }
        putLe32(e.payload, 4 + n * 4, 0);
        sensorQueue.addLast(e);
        return true;
    }

    boolean isEmpty() {
        return inputQueue.isEmpty() && sensorQueue.isEmpty();
    }

    void reset() {
        while (!inputQueue.isEmpty()) recycleEvent(inputQueue.pollFirst());
        while (!sensorQueue.isEmpty()) recycleEvent(sensorQueue.pollFirst());
        sentTime = 0;
    }

    /**
     * Drains one priority-ordered batch (input before sensors) into `batch`, framing any
     * required TIME packets in the exact order events will be written to the socket.
     *
     * Requires `batch.length` to be at least `TIME_SIZE + max_payload_size` (68 bytes).
     */
    int drainBatch(byte[] batch) {
        ArrayDeque<Event> q = !inputQueue.isEmpty() ? inputQueue : sensorQueue;
        int len = 0;
        while (!q.isEmpty()) {
            Event next = q.peekFirst();
            boolean emitTime = next.hasTime && next.nanos != sentTime;
            int need = (emitTime ? TIME_SIZE : 0) + next.length;
            if (len > 0 && len + need > batch.length) break;
            if (need > batch.length) {
                throw new IllegalArgumentException("batch buffer too small: " + batch.length + " < " + need);
            }
            q.pollFirst();
            if (emitTime) {
                putLe32(batch, len, TIME);
                putLe64(batch, len + 4, next.nanos);
                putLe64(batch, len + 12, 0L);
                len += TIME_SIZE;
                sentTime = next.nanos;
            }
            byte[] src = next.large != null ? next.large : next.payload;
            System.arraycopy(src, 0, batch, len, next.length);
            len += next.length;
            recycleEvent(next);
        }
        return len;
    }
}
