package com.trading.runtime;

import com.lmax.disruptor.*;
import com.lmax.disruptor.dsl.Disruptor;
import com.lmax.disruptor.dsl.ProducerType;
import com.trading.core.model.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

public final class MatchingEngine {

    private static final Logger log = LoggerFactory.getLogger(MatchingEngine.class);

    private final int ringBufferSize;
    private final int partitionCount;
    private final Map<String, Instrument> instruments;
    private final Map<String, Integer> symbolToPartition;
    private final MatchingPartition[] partitions;

    private Disruptor<EngineEvent> disruptor;
    private RingBuffer<EngineEvent> ringBuffer;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicLong admissionSequence = new AtomicLong(0);

    public MatchingEngine(int ringBufferSize, int partitionCount, List<Instrument> instrumentList) {
        this(ringBufferSize, partitionCount, instrumentList, 1, 1);
    }

    public MatchingEngine(int ringBufferSize, int partitionCount, List<Instrument> instrumentList,
                          long startOrderId, long startTradeId) {
        this.ringBufferSize = ringBufferSize;
        this.partitionCount = partitionCount;
        this.instruments = new LinkedHashMap<>();
        this.symbolToPartition = new HashMap<>();
        this.partitions = new MatchingPartition[partitionCount];

        Map<Integer, Map<String, Instrument>> partitionInstruments = new HashMap<>();
        for (int i = 0; i < partitionCount; i++) {
            partitionInstruments.put(i, new LinkedHashMap<>());
        }

        for (Instrument inst : instrumentList) {
            instruments.put(inst.symbol(), inst);
            int partition = Math.abs(inst.symbol().hashCode()) % partitionCount;
            symbolToPartition.put(inst.symbol(), partition);
            partitionInstruments.get(partition).put(inst.symbol(), inst);
        }

        for (int i = 0; i < partitionCount; i++) {
            partitions[i] = new MatchingPartition(i, partitionInstruments.get(i), startOrderId, startTradeId);
        }
    }

    @SuppressWarnings("unchecked")
    public void start() {
        if (!running.compareAndSet(false, true)) {
            throw new IllegalStateException("Engine already running");
        }

        disruptor = new Disruptor<>(
                EngineEvent::new,
                ringBufferSize,
                r -> {
                    Thread t = new Thread(r, "matching-disruptor");
                    t.setDaemon(true);
                    return t;
                },
                ProducerType.MULTI,
                new BusySpinWaitStrategy()
        );

        disruptor.handleEventsWith(this::handleEvent);
        disruptor.setDefaultExceptionHandler(new ExceptionHandler<>() {
            @Override
            public void handleEventException(Throwable ex, long sequence, EngineEvent event) {
                log.error("Error processing event at sequence {}", sequence, ex);
                if (event.callback() != null) {
                    event.callback().onError(new RuntimeException("Engine error", ex));
                }
            }

            @Override
            public void handleOnStartException(Throwable ex) {
                log.error("Error starting disruptor", ex);
            }

            @Override
            public void handleOnShutdownException(Throwable ex) {
                log.error("Error shutting down disruptor", ex);
            }
        });

        ringBuffer = disruptor.start();
        log.info("Matching engine started: {} partitions, ring buffer size {}", partitionCount, ringBufferSize);
    }

    public void stop(long timeout, TimeUnit unit) throws InterruptedException {
        if (!running.compareAndSet(true, false)) return;

        CountDownLatch shutdownLatch = new CountDownLatch(1);

        boolean published = ringBuffer.tryPublishEvent((event, seq) -> {
            event.setShutdown();
        });

        if (!published) {
            log.warn("Could not publish shutdown event, forcing shutdown");
        }

        try {
            disruptor.shutdown(timeout, unit);
        } catch (TimeoutException e) {
            log.warn("Disruptor shutdown timed out, halting");
            disruptor.halt();
        }

        log.info("Matching engine stopped");
    }

    public boolean submitOrder(OrderCommand cmd, ResultCallback callback) {
        if (!running.get()) return false;

        long seq = admissionSequence.incrementAndGet();
        return ringBuffer.tryPublishEvent((event, sequence) -> {
            event.setPlaceOrder(cmd, seq, callback);
        });
    }

    public boolean submitCancel(CancelCommand cmd, ResultCallback callback) {
        if (!running.get()) return false;

        long seq = admissionSequence.incrementAndGet();
        return ringBuffer.tryPublishEvent((event, sequence) -> {
            event.setCancelOrder(cmd, seq, callback);
        });
    }

    private void handleEvent(EngineEvent event, long sequence, boolean endOfBatch) {
        try {
            switch (event.type()) {
                case PLACE_ORDER -> {
                    OrderCommand cmd = event.orderCommand();
                    int partition = symbolToPartition.getOrDefault(cmd.symbol(), 0);
                    OrderResult result = partitions[partition].processOrder(cmd);
                    if (event.callback() != null) {
                        event.callback().onOrderResult(result);
                    }
                }
                case CANCEL_ORDER -> {
                    CancelCommand cmd = event.cancelCommand();
                    int partition = findPartitionForCancel(cmd.orderId());
                    CancelResult result = partitions[partition].processCancel(cmd);
                    if (event.callback() != null) {
                        event.callback().onCancelResult(result);
                    }
                }
                case SHUTDOWN -> {
                    log.info("Shutdown event received, draining complete");
                }
            }
        } finally {
            event.clear();
        }
    }

    private int findPartitionForCancel(long orderId) {
        for (MatchingPartition partition : partitions) {
            for (var symbol : instruments.keySet()) {
                var book = partition.getBook(symbol);
                if (book != null && book.getOrder(orderId) != null) {
                    return partition.partitionId();
                }
            }
        }
        return 0;
    }

    public boolean isRunning() { return running.get(); }
    public Instrument getInstrument(String symbol) { return instruments.get(symbol); }
    public Collection<Instrument> instruments() { return instruments.values(); }
    public MatchingPartition getPartition(int index) { return partitions[index]; }
}
