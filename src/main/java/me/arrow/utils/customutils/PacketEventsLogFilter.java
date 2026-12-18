package me.arrow.utils.customutils;

import com.github.retrooper.packetevents.settings.PacketEventsSettings;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.filter.AbstractFilter;

import java.util.logging.Logger;
import java.util.regex.Pattern;

public final class PacketEventsLogFilter {
    private static Runnable cleanup;

    private PacketEventsLogFilter() {}

    public static void install(PacketEventsSettings settings) {
        if (cleanup != null) return;
        try {
            Runnable remove = RelocationFilter.attach();
            boolean debug = settings.isDebugEnabled();
            boolean fullTrace = settings.isFullStackTraceEnabled();
            cleanup = () -> {
                settings.debug(debug).fullStackTrace(fullTrace);
                remove.run();
            };
            settings.debug(true).fullStackTrace(false);
        } catch (LinkageError | RuntimeException error) {
            Logger.getLogger("ArrowV2").warning("Could not filter PacketEvents diagnostics. Keeping existing settings. " + error);
        }
    }

    public static void uninstall() {
        if (cleanup == null) return;
        cleanup.run();
        cleanup = null;
    }

    // Paper routes PacketEvents console components through the root logger.
    private static final class RelocationFilter extends AbstractFilter {
        private static final Pattern COLORS = Pattern.compile("\\u001B\\[[0-9;]*m|§[0-9a-fA-Fk-oK-OrR]");

        static Runnable attach() {
            LoggerContext context = (LoggerContext) LogManager.getContext(false);
            LoggerConfig root = context.getConfiguration().getRootLogger();
            RelocationFilter filter = new RelocationFilter();
            filter.start();
            root.addFilter(filter);
            return () -> {
                root.removeFilter(filter);
                filter.stop();
            };
        }

        @Override
        public Result filter(LogEvent event) {
            if (event.getLevel() != Level.INFO || event.getThrown() != null || event.getMessage() == null) {
                return Result.NEUTRAL;
            }
            String text = event.getMessage().getFormattedMessage();
            if (text == null || !text.contains(" handlers, pipeline: [")) return Result.NEUTRAL;
            text = COLORS.matcher(text).replaceAll("");
            return text.startsWith("[packetevents] Relocating ") || text.startsWith("[packetevents] Relocated ")
                    ? Result.DENY : Result.NEUTRAL;
        }
    }
}
