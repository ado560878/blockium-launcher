package com.blockium.agent;

import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.text.SimpleDateFormat;
import java.util.Date;

/**
 * Console and file output for the agent.
 *
 * The agent loads before Minecraft's logging back end is ready, so a logging
 * framework cannot be used here: whatever it binds to at that point is thrown
 * away when the game reconfigures logging. Writing to the standard streams is
 * what the game captures into `latest.log`, which makes the launcher's
 * "cosmetics did not attach" report possible at all.
 *
 * A modding loader can also swallow the stream before the game's logger exists,
 * so every line is mirrored into `blockium-agent.log` next to the look file.
 * That file is the one place a diagnostic survives no matter how the client
 * was started or how quickly the launcher closed.
 */
final class Log {
	private static final String PREFIX = "[Blockium] ";
	private static final String FILE_NAME = "blockium-agent.log";
	private static final long MAX_BYTES = 262144;
	private static final SimpleDateFormat CLOCK = new SimpleDateFormat("HH:mm:ss");

	private static PrintWriter file;
	private static boolean opened;

	private Log() {
	}

	static void info(String message) {
		write(PREFIX + message);
	}

	static void warn(String message) {
		write(PREFIX + "WARN " + message);
	}

	static void error(String message) {
		write(PREFIX + "ERROR " + message);
	}

	static void debug(String message) {
		if (Boolean.getBoolean("blockium.debug")) {
			write(PREFIX + "DEBUG " + message);
		}
	}

	private static synchronized void write(String line) {
		System.out.println(line);

		try {
			if (!opened) {
				opened = true;
				file = openFile();
			}

			if (file != null) {
				String stamp;
				synchronized (CLOCK) {
					stamp = CLOCK.format(new Date());
				}
				file.println(stamp + " " + line);
			}
		} catch (Throwable ignored) {
			// The file is a convenience; the console already carried the line.
		}
	}

	private static PrintWriter openFile() {
		String look = System.getProperty("blockium.look");
		if (look == null || look.isEmpty()) {
			return null;
		}

		Path parent;
		try {
			parent = Paths.get(look).toAbsolutePath().getParent();
		} catch (Exception invalid) {
			return null;
		}
		if (parent == null) {
			return null;
		}

		try {
			Files.createDirectories(parent);
			Path log = parent.resolve(FILE_NAME);
			if (Files.exists(log) && Files.size(log) > MAX_BYTES) {
				Files.delete(log);
			}
			return new PrintWriter(
				new OutputStreamWriter(new FileOutputStream(log.toFile(), true), StandardCharsets.UTF_8),
				true
			);
		} catch (Throwable unavailable) {
			return null;
		}
	}
}
