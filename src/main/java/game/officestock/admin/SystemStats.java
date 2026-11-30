package game.officestock.admin;

import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** 서버 자원 사용량. 컨테이너 안에서도 /proc/meminfo는 서버 전체 값이다. 추가 프로그램 없이 JVM이 아는 값만 읽는다. */
final class SystemStats {
    private SystemStats() {}

    static Map<String, Object> read() {
        var stats = new LinkedHashMap<String, Object>();
        var runtime = Runtime.getRuntime();
        var memory = ManagementFactory.getMemoryMXBean();
        stats.put("uptimeSeconds", ManagementFactory.getRuntimeMXBean().getUptime() / 1000);
        stats.put("heapUsedBytes", memory.getHeapMemoryUsage().getUsed());
        stats.put("heapMaxBytes", runtime.maxMemory());
        stats.put("nonHeapUsedBytes", memory.getNonHeapMemoryUsage().getUsed());
        stats.put("threads", ManagementFactory.getThreadMXBean().getThreadCount());
        var os = ManagementFactory.getOperatingSystemMXBean();
        stats.put("processors", os.getAvailableProcessors());
        stats.put("loadAverage", os.getSystemLoadAverage());
        if (os instanceof com.sun.management.OperatingSystemMXBean sun) {
            stats.put("cpuPercent", percent(sun.getCpuLoad()));
            stats.put("processCpuPercent", percent(sun.getProcessCpuLoad()));
        }
        var meminfo = meminfo();
        if (!meminfo.isEmpty()) {
            stats.put("memTotalBytes", meminfo.getOrDefault("MemTotal", 0L));
            stats.put("memAvailableBytes", meminfo.getOrDefault("MemAvailable", 0L));
            stats.put("swapTotalBytes", meminfo.getOrDefault("SwapTotal", 0L));
            stats.put("swapFreeBytes", meminfo.getOrDefault("SwapFree", 0L));
        } else if (os instanceof com.sun.management.OperatingSystemMXBean sun) {
            stats.put("memTotalBytes", sun.getTotalMemorySize());
            stats.put("memAvailableBytes", sun.getFreeMemorySize());
            stats.put("swapTotalBytes", sun.getTotalSwapSpaceSize());
            stats.put("swapFreeBytes", sun.getFreeSwapSpaceSize());
        }
        var root = new File("/");
        stats.put("diskTotalBytes", root.getTotalSpace());
        stats.put("diskFreeBytes", root.getUsableSpace());
        return stats;
    }

    private static Double percent(double load) {
        return load < 0 ? null : Math.round(load * 1000) / 10.0;
    }

    /** /proc/meminfo(kB)를 바이트로. 리눅스가 아니면 빈 맵. */
    private static Map<String, Long> meminfo() {
        var values = new HashMap<String, Long>();
        try {
            for (var line : Files.readAllLines(Path.of("/proc/meminfo"))) {
                var parts = line.split("\\s+");
                if (parts.length >= 2 && parts[0].endsWith(":"))
                    values.put(parts[0].substring(0, parts[0].length() - 1), Long.parseLong(parts[1]) * 1024);
            }
        } catch (IOException | NumberFormatException | SecurityException e) {
            return Map.of();
        }
        return values;
    }
}
