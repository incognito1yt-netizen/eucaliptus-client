package com.eucaliptus.client.util;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Bounded FIFO delay queue ported from BK Client's {@code FakeLagBatch}.
 *
 * <p>Every entry gets its own deadline: {@code now + hold}, clamped so it can never
 * overtake the entry in front of it. That makes the queue strictly FIFO even when the
 * delay slider is dragged while packets are already waiting, and it is what gives
 * FakeLag its "pulse" release - once the head matures, the whole snapshot goes out in
 * order instead of one packet per tick.
 *
 * <p>No Minecraft types: this is pure bookkeeping, timed in nanoseconds.
 */
public final class FakeLagBatch<T> {

    private record Entry<T>(T item, long started, long deadline) {
    }

    private final int capacity;
    private final ArrayDeque<Entry<T>> queue = new ArrayDeque<>();

    public FakeLagBatch(int capacity) {
        if (capacity < 1) throw new IllegalArgumentException("capacity");
        this.capacity = capacity;
    }

    /** The hold window for a configured delay, kept inside the slider's own range. */
    public static double holdMillisFor(double delay) {
        return Double.isFinite(delay) ? Math.clamp(delay, 50.0, 400.0) : 200.0;
    }

    public boolean isEmpty() {
        return queue.isEmpty();
    }

    public boolean isFull() {
        return queue.size() >= capacity;
    }

    public void add(T item, long now, double delayMillis) {
        if (isFull()) throw new IllegalStateException("Queue capacity exceeded");
        long deadline = now + (long) (holdMillisFor(delayMillis) * 1_000_000.0);
        if (!queue.isEmpty()) deadline = Math.max(deadline, queue.getLast().deadline());
        queue.addLast(new Entry<>(item, now, deadline));
    }

    /** Hold window of the head entry, which can exceed the slider value behind a longer one. */
    public double holdMillis() {
        Entry<T> head = queue.peekFirst();
        return head == null ? 0.0 : (head.deadline() - head.started()) / 1_000_000.0;
    }

    public boolean due(long now) {
        return !queue.isEmpty() && now >= queue.getFirst().deadline();
    }

    /** 1.0 right after enqueue, 0.0 at the deadline; 0 when empty. */
    public float remainingFraction(long now) {
        Entry<T> head = queue.peekFirst();
        return head == null ? 0.0f
                : Math.clamp((float) (head.deadline() - now) / (head.deadline() - head.started()), 0.0f, 1.0f);
    }

    public List<T> drainDue(long now) {
        List<T> result = new ArrayList<>();
        while (due(now)) result.add(queue.removeFirst().item());
        return result;
    }

    /** BK's pulse: expire the head, then replay the whole snapshot in FIFO order. */
    public List<T> drainBatchDue(long now) {
        return due(now) ? drain() : List.of();
    }

    public List<T> drain() {
        List<T> result = new ArrayList<>();
        while (!queue.isEmpty()) result.add(queue.removeFirst().item());
        return result;
    }

    public void clear() {
        queue.clear();
    }
}