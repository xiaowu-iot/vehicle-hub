package io.github.xiaowuiot.vehicle.access.rawlog;

import io.github.xiaowuiot.vehicle.core.device.RawMessageLog.RawMessage;
import lombok.extern.slf4j.Slf4j;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;
import java.util.regex.Pattern;

/**
 * 单台终端的全量抓包写盘：{@code {dataDir}/capture/{终端号}-{yyyyMMdd}.log}，每行一帧。
 * <p>
 * IO 线程只往有界队列里放一条记录；一个虚拟线程负责写文件、按天换文件、关闭不再抓包的文件。
 * 队列满了直接丢弃并计数，写盘慢不能反压到接入链路。
 */
@Slf4j
public class CaptureWriter implements AutoCloseable {

    private static final Pattern SAFE = Pattern.compile("[^0-9A-Za-z_-]");
    private static final DateTimeFormatter DAY = DateTimeFormatter.BASIC_ISO_DATE;

    private final Path dir;
    private final ZoneId zone;
    private final Set<String> capturing = ConcurrentHashMap.newKeySet();
    private final BlockingQueue<Item> queue;
    private final LongAdder dropped = new LongAdder();
    private final Thread worker;
    private volatile boolean running = true;

    /** 只在写线程里访问。 */
    private final Map<String, OpenFile> files = new HashMap<>();

    public CaptureWriter(Path dir, ZoneId zone, int queueCapacity) {
        this.dir = dir;
        this.zone = zone;
        this.queue = new ArrayBlockingQueue<>(Math.max(16, queueCapacity));
        this.worker = Thread.ofVirtual().name("vh-access-capture").start(this::run);
    }

    public boolean capturing(String terminalId) {
        return capturing.contains(terminalId);
    }

    public void setCapturing(String terminalId, boolean enabled) {
        if (enabled) {
            if (capturing.add(terminalId)) {
                log.info("终端 {} 开始全量抓包，写入 {}", terminalId, dir);
            }
        } else if (capturing.remove(terminalId)) {
            log.info("终端 {} 停止全量抓包", terminalId);
            // 关闭文件的动作也交给写线程，避免和正在进行的写入竞争
            queue.offer(new Item(terminalId, null));
        }
    }

    void offer(String terminalId, RawMessage message) {
        if (!queue.offer(new Item(terminalId, message))) {
            dropped.increment();
        }
    }

    /** 队列满被丢弃的条数。 */
    public long dropped() {
        return dropped.sum();
    }

    private void run() {
        while (running || !queue.isEmpty()) {
            try {
                Item item = queue.poll(1, TimeUnit.SECONDS);
                if (item == null) {
                    continue;
                }
                handle(item);
                // 攒一批再刷盘：抓包时一秒可能几十帧，逐行 flush 太浪费
                if (queue.isEmpty()) {
                    flushAll();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (RuntimeException e) {
                log.warn("写抓包文件出错", e);
            }
        }
        files.keySet().forEach(this::closeFile);
        files.clear();
    }

    private void handle(Item item) {
        if (item.message == null) {
            closeFile(item.terminalId);
            files.remove(item.terminalId);
            return;
        }
        ZonedDateTime time = item.message.time().atZone(zone);
        try {
            OpenFile file = fileFor(item.terminalId, time.toLocalDate());
            RawMessage m = item.message;
            file.writer.write("%s %s 0x%04X %s%s%n".formatted(time.toOffsetDateTime(), m.direction(),
                    m.messageId() & 0xFFFF, m.hex(), m.problem() == null ? "" : " # " + m.problem()));
        } catch (IOException e) {
            log.warn("写终端 {} 的抓包文件失败：{}", item.terminalId, e.toString());
        }
    }

    private OpenFile fileFor(String terminalId, LocalDate day) throws IOException {
        OpenFile file = files.get(terminalId);
        if (file != null && file.day.equals(day)) {
            return file;
        }
        closeFile(terminalId);
        Files.createDirectories(dir);
        Path path = dir.resolve(SAFE.matcher(terminalId).replaceAll("_") + "-" + day.format(DAY) + ".log");
        BufferedWriter writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        file = new OpenFile(day, writer);
        files.put(terminalId, file);
        return file;
    }

    private void flushAll() {
        files.forEach((id, f) -> {
            try {
                f.writer.flush();
            } catch (IOException e) {
                log.warn("刷新终端 {} 的抓包文件失败：{}", id, e.toString());
            }
        });
    }

    private void closeFile(String terminalId) {
        OpenFile f = files.get(terminalId);
        if (f != null) {
            try {
                f.writer.close();
            } catch (IOException e) {
                log.debug("关闭抓包文件失败", e);
            }
        }
    }

    @Override
    public void close() {
        running = false;
        try {
            if (!worker.join(Duration.ofSeconds(5))) {
                worker.interrupt();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            worker.interrupt();
        }
    }

    private record Item(String terminalId, RawMessage message) {
    }

    private record OpenFile(LocalDate day, BufferedWriter writer) {
    }
}
