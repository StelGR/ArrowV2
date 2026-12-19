package me.arrow.utils.customutils;

import com.github.retrooper.packetevents.settings.PacketEventsSettings;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.Marker;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.filter.AbstractFilter;
import org.apache.logging.log4j.message.Message;
import org.bukkit.Bukkit;

import java.util.regex.Pattern;

public final class PacketEventsLogFilter {
    private static Runnable cleanup;

    private PacketEventsLogFilter() {}

    public static synchronized void install(PacketEventsSettings settings) {
        if (cleanup != null) return;
        boolean debug = settings.isDebugEnabled();
        boolean fullTrace = settings.isFullStackTraceEnabled();
        // Debug mode also logs every status handshake and handler relocation.
        settings.debug(false).fullStackTrace(false);
        cleanup = () -> settings.debug(debug).fullStackTrace(fullTrace);
        try {
            ClassLoader serverLoader = Bukkit.getServer().getClass().getClassLoader();
            LoggerContext context = LoggerContext.getContext(serverLoader, false, null);
            Configuration config = context.getConfiguration();
            NoiseFilter filter = new NoiseFilter();
            filter.start();
            config.addFilter(filter);
            context.updateLoggers();
            cleanup = () -> {
                config.removeFilter(filter);
                context.updateLoggers();
                filter.stop();
                settings.debug(debug).fullStackTrace(fullTrace);
            };
        } catch (LinkageError | RuntimeException error) {
            java.util.logging.Logger.getLogger("ArrowV2").warning(
                    "Could not install PacketEvents console filter: " + error);
        }
    }

    public static synchronized void uninstall() {
        if (cleanup == null) return;
        cleanup.run();
        cleanup = null;
    }

    private static final class NoiseFilter extends AbstractFilter {
        private static final Pattern COLORS = Pattern.compile("\\u001B\\[[0-9;]*m|§[0-9a-fA-Fk-oK-OrR]");

        private Result match(String logger, String text) {
            if (text == null || (!"packetevents".equalsIgnoreCase(logger) && !text.contains("[packetevents]"))) {
                return Result.NEUTRAL;
            }
            String line = COLORS.matcher(text).replaceAll("").trim();
            if (line.startsWith("[packetevents]")) line = line.substring("[packetevents]".length()).trim();
            if (line.startsWith("Disconnected null ")
                    || (line.startsWith("Processed handshake for ") && line.contains(": STATUS / "))
                    || (line.startsWith("Transitioned null's ") && line.endsWith(" into STATUS state!"))
                    || ((line.startsWith("Relocating ") || line.startsWith("Relocated "))
                        && line.contains(" handlers, pipeline: ["))) {
                return Result.DENY;
            }
            return Result.NEUTRAL;
        }

        @Override
        public Result filter(LogEvent event) {
            if (event.getThrown() != null || event.getMessage() == null) return Result.NEUTRAL;
            return match(event.getLoggerName(), event.getMessage().getFormattedMessage());
        }

        @Override
        public Result filter(Logger logger, Level level, Marker marker, Message message, Throwable error) {
            return error == null && message != null ? match(logger.getName(), message.getFormattedMessage()) : Result.NEUTRAL;
        }

        @Override
        public Result filter(Logger logger, Level level, Marker marker, Object message, Throwable error) {
            return error == null && message != null ? match(logger.getName(), message.toString()) : Result.NEUTRAL;
        }

        @Override
        public Result filter(Logger logger, Level level, Marker marker, String message, Object... parameters) {
            return match(logger.getName(), message);
        }
    }
}
