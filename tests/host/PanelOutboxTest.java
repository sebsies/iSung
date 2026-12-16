// SPDX-License-Identifier: GPL-3.0-or-later
package ios.isung.sebs;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Regression tests for PanelOutbox priority ordering and wire-order TIME framing. */
public final class PanelOutboxTest {
    private static final int TOUCH = 0x43544449;         // 'IDTC'
    private static final int POINTER = 0x54504449;       // 'IDPT'
    private static final int KEY = 0x594B4449;           // 'IDKY'
    private static final int SENSOR = 0x4E534449;        // 'IDSN'
    private static final int DEVICE_MOTION = 0x4D444449; // 'IDDM'

    private static byte[] pkt20(int magic, int a, int b, float x, float y) {
        return ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(magic).putInt(a).putInt(b).putFloat(x).putFloat(y).array();
    }

    private static byte[] dm48() {
        ByteBuffer b = ByteBuffer.allocate(48).order(ByteOrder.LITTLE_ENDIAN).putInt(DEVICE_MOTION);
        for (int i = 0; i < 10; i++) b.putFloat(i * 0.1f);
        return b.putInt(0).array();
    }

    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    public static void main(String[] args) {
        PanelOutbox out = new PanelOutbox();
        byte[] buf = new byte[1024];

        // 1. Sensor(T=100) queued before multi-touch(T=100, f0 + f1):
        //    Touches drain first, MUST emit TIME(100) once, and second finger deduplicates TIME.
        out.enqueueSensor(100L, pkt20(SENSOR, 1, 0, 1f, 2f));
        out.enqueueInput(true, 100L, pkt20(TOUCH, 0, 0, 10f, 20f));
        out.enqueueInput(true, 100L, pkt20(TOUCH, 1, 0, 30f, 40f));

        int n1 = out.drainBatch(buf);
        check(n1 == 60, "expected 60 bytes for input batch, got " + n1);
        ByteBuffer r1 = ByteBuffer.wrap(buf, 0, n1).order(ByteOrder.LITTLE_ENDIAN);
        check(r1.getInt() == PanelOutbox.TIME && r1.getLong() == 100L, "first packet must be TIME(100)");
        r1.getLong();
        check(r1.getInt() == TOUCH && r1.getInt() == 0 && r1.getInt() == 0, "second packet must be TOUCH f0 DOWN");
        r1.getFloat(); r1.getFloat();
        check(r1.getInt() == TOUCH && r1.getInt() == 1 && r1.getInt() == 0, "third packet must be TOUCH f1 DOWN");

        // Next drain pops sensor(T=100); wire sentTime is already 100, so no duplicate TIME.
        int n2 = out.drainBatch(buf);
        check(n2 == 20, "expected 20 bytes for sensor at same timestamp, got " + n2);
        ByteBuffer r2 = ByteBuffer.wrap(buf, 0, n2).order(ByteOrder.LITTLE_ENDIAN);
        check(r2.getInt() == SENSOR, "expected SENSOR packet");

        // 2. Sensor(T=200) queued before touch(T=205) then deviceMotion(T=205):
        //    Touch(205) goes out first with TIME(205); sensor(200) and deviceMotion(205)
        //    each carry their own TIME packets on the wire so timestamps never misassociate.
        out.enqueueSensor(200L, pkt20(SENSOR, 1, 0, 0f, 0f));
        out.enqueueInput(true, 205L, pkt20(TOUCH, 0, 1, 12f, 22f));
        out.enqueueSensor(205L, dm48());

        int n3 = out.drainBatch(buf);
        check(n3 == 40, "expected TIME(205)+TOUCH(205) = 40 bytes, got " + n3);
        ByteBuffer r3 = ByteBuffer.wrap(buf, 0, n3).order(ByteOrder.LITTLE_ENDIAN);
        check(r3.getInt() == PanelOutbox.TIME && r3.getLong() == 205L, "touch must emit TIME(205)");

        int n4 = out.drainBatch(buf);
        check(n4 == 108, "expected 108 bytes for two sensors with distinct timestamps, got " + n4);
        ByteBuffer r4 = ByteBuffer.wrap(buf, 0, n4).order(ByteOrder.LITTLE_ENDIAN);
        check(r4.getInt() == PanelOutbox.TIME && r4.getLong() == 200L, "sensor1 must emit TIME(200)");
        r4.getLong();
        check(r4.getInt() == SENSOR, "sensor1 payload");
        r4.position(r4.position() + 16);
        check(r4.getInt() == PanelOutbox.TIME && r4.getLong() == 205L, "sensor2 must emit TIME(205)");
        r4.getLong();
        check(r4.getInt() == DEVICE_MOTION, "sensor2 payload");

        // 3. Non-timestamped KEY does not clobber sentTime; POINTER(205) reuses 205.
        out.enqueueInput(false, 0L, pkt20(KEY, 0x07, 4, 1, 0));
        out.enqueueInput(true, 205L, pkt20(POINTER, 1, 0, 5f, 6f));
        int n5 = out.drainBatch(buf);
        check(n5 == 40, "expected KEY+POINTER without extra TIME, got " + n5);

        // 4. Reconnect resets sentTime to 0 so T=205 re-emits TIME(205).
        out.reset();
        check(out.isEmpty(), "reset must clear queues");
        out.enqueueInput(true, 205L, pkt20(TOUCH, 0, 2, 12f, 22f));
        int n6 = out.drainBatch(buf);
        check(n6 == 40, "expected TIME(205)+TOUCH after reset, got " + n6);
        ByteBuffer r6 = ByteBuffer.wrap(buf, 0, n6).order(ByteOrder.LITTLE_ENDIAN);
        check(r6.getInt() == PanelOutbox.TIME && r6.getLong() == 205L, "reconnect must re-emit TIME(205)");

        // 5. Explicit nanos=0 after non-zero timestamp emits TIME(0) ("now").
        out.enqueueInput(true, 0L, pkt20(TOUCH, 0, 3, 0f, 0f));
        int n7 = out.drainBatch(buf);
        check(n7 == 40, "expected TIME(0)+TOUCH after non-zero time, got " + n7);
        ByteBuffer r7 = ByteBuffer.wrap(buf, 0, n7).order(ByteOrder.LITTLE_ENDIAN);
        check(r7.getInt() == PanelOutbox.TIME && r7.getLong() == 0L, "must emit TIME(0)");

        // 6. Sensor backpressure caps buffered samples without affecting input queue.
        int accepted = 0;
        for (int i = 0; i < 20; i++) {
            if (out.enqueueSensor(300L + i, pkt20(SENSOR, 1, 0, i, 0))) accepted++;
        }
        check(accepted == PanelOutbox.MAX_SENSOR_BACKLOG + 1, "expected 9 buffered sensor samples, got " + accepted);

        // 7. Batch splitting when buffer fills mid-queue preserves all events and timestamps.
        byte[] small = new byte[80];
        int totalEvents = 0;
        while (!out.isEmpty()) {
            int n = out.drainBatch(small);
            check(n > 0 && n <= small.length, "invalid small batch size " + n);
            totalEvents += n / 40;
        }
        check(totalEvents == accepted, "expected all " + accepted + " sensor events drained, got " + totalEvents);

        // 8. Primitive enqueueInput20/40, enqueueSensor20, enqueueDeviceMotion match ByteBuffer layout.
        out.reset();
        out.enqueueInput20(true, 500L, TOUCH, 2, 1,
                Float.floatToRawIntBits(11.5f), Float.floatToRawIntBits(22.5f));
        out.enqueueInput40(false, 0L, KEY, 0x07, 0x28, 1, 0, KEY, 0x07, 0x28, 0, 0);
        out.enqueueSensor20(500L, SENSOR, 3,
                Float.floatToRawIntBits(0.5f), Float.floatToRawIntBits(-0.5f), Float.floatToRawIntBits(9.8f));
        float[] dm = new float[10];
        for (int i = 0; i < 10; i++) dm[i] = i * 0.25f;
        out.enqueueDeviceMotion(510L, DEVICE_MOTION, dm);

        int np1 = out.drainBatch(buf);
        check(np1 == 80, "expected TIME+TOUCH20+KEY40 = 80 bytes, got " + np1);
        ByteBuffer rp1 = ByteBuffer.wrap(buf, 0, np1).order(ByteOrder.LITTLE_ENDIAN);
        check(rp1.getInt() == PanelOutbox.TIME && rp1.getLong() == 500L, "primitive TIME(500)");
        rp1.getLong();
        check(rp1.getInt() == TOUCH && rp1.getInt() == 2 && rp1.getInt() == 1
                && rp1.getFloat() == 11.5f && rp1.getFloat() == 22.5f, "primitive TOUCH20 payload");
        check(rp1.getInt() == KEY && rp1.getInt() == 0x07 && rp1.getInt() == 0x28
                && rp1.getInt() == 1 && rp1.getInt() == 0, "primitive KEY40 part 1");
        check(rp1.getInt() == KEY && rp1.getInt() == 0x07 && rp1.getInt() == 0x28
                && rp1.getInt() == 0 && rp1.getInt() == 0, "primitive KEY40 part 2");

        int np2 = out.drainBatch(buf);
        check(np2 == 88, "expected SENSOR20 + TIME(510) + DM48 = 88 bytes, got " + np2);
        ByteBuffer rp2 = ByteBuffer.wrap(buf, 0, np2).order(ByteOrder.LITTLE_ENDIAN);
        check(rp2.getInt() == SENSOR && rp2.getInt() == 3
                && rp2.getFloat() == 0.5f && rp2.getFloat() == -0.5f && rp2.getFloat() == 9.8f,
                "primitive SENSOR20 payload");
        check(rp2.getInt() == PanelOutbox.TIME && rp2.getLong() == 510L, "primitive TIME(510)");
        rp2.getLong();
        check(rp2.getInt() == DEVICE_MOTION, "primitive DEVICE_MOTION magic");
        for (int i = 0; i < 10; i++) check(rp2.getFloat() == i * 0.25f, "primitive DEVICE_MOTION float " + i);
        check(rp2.getInt() == 0, "primitive DEVICE_MOTION trailing 0");

        // 9. Recycling across >128 frames never leaks event lengths across 48B/40B/20B/reset.
        for (int i = 0; i < 200; i++) {
            out.enqueueInput40(true, 600L + i, KEY, i, 1, 2, 3, KEY, i, 4, 5, 6);
            out.enqueueInput20(true, 600L + i, TOUCH, 0, 1,
                    Float.floatToRawIntBits(i), Float.floatToRawIntBits(i + 1));
            int nr = out.drainBatch(buf);
            check(nr == 80, "recycle batch size expected 80, got " + nr);
        }
        out.enqueueSensor(700L, pkt20(SENSOR, 1, 0, 1f, 2f));
        out.reset();
        check(out.isEmpty(), "reset after recycle must empty queues");

        System.out.println("PanelOutboxTest: passed");
    }
}
