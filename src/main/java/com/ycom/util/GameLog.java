package com.ycom.util;

import java.util.logging.ConsoleHandler;
import java.util.logging.Formatter;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/**
 * Lightweight logging front for the whole game, backed by
 * {@code java.util.logging} so no dependency is added. One shared logger with
 * a compact single-line console format; callers use printf-style templates.
 * Intended for rare, meaningful events (startup, run seeds, migrations,
 * missing resources, tick overruns) — never for per-frame chatter.
 */
public final class GameLog {

    private static final Logger LOGGER = createLogger();

    private GameLog() {
    }

    private static Logger createLogger() {
        Logger logger = Logger.getLogger("com.ycom");
        logger.setUseParentHandlers(false);
        if (logger.getHandlers().length == 0) {
            Handler handler = new ConsoleHandler();
            handler.setLevel(Level.ALL);
            handler.setFormatter(new Formatter() {
                @Override
                public String format(LogRecord record) {
                    String base = String.format("[YCOM %1$tT %2$s] %3$s%n",
                            record.getMillis(), record.getLevel().getName(),
                            formatMessage(record));
                    Throwable thrown = record.getThrown();
                    if (thrown == null) {
                        return base;
                    }
                    java.io.StringWriter sw = new java.io.StringWriter();
                    thrown.printStackTrace(new java.io.PrintWriter(sw));
                    return base + sw;
                }
            });
            logger.addHandler(handler);
        }
        logger.setLevel(Level.INFO);
        return logger;
    }

    public static void info(String format, Object... args) {
        log(Level.INFO, format, args);
    }

    public static void warn(String format, Object... args) {
        log(Level.WARNING, format, args);
    }

    public static void error(String format, Object... args) {
        log(Level.SEVERE, format, args);
    }

    public static void error(String message, Throwable thrown) {
        LOGGER.log(Level.SEVERE, message, thrown);
    }

    private static void log(Level level, String format, Object[] args) {
        if (LOGGER.isLoggable(level)) {
            LOGGER.log(level, args == null || args.length == 0
                    ? format : String.format(format, args));
        }
    }
}
