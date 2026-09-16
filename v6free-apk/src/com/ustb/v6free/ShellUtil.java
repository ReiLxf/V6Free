package com.ustb.v6free;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** 执行普通 shell 与 root(su) 命令，输出与退出码都保留。 */
public final class ShellUtil {

    public static final class Result {
        public final int code;
        public final String output;
        public final String error;

        Result(int code, String out, String err) {
            this.code = code;
            this.output = out == null ? "" : out;
            this.error = err == null ? "" : err;
        }

        public String full() {
            StringBuilder sb = new StringBuilder();
            if (!output.isEmpty()) {
                sb.append(output);
            }
            if (!error.isEmpty()) {
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append("[stderr] ").append(error);
            }
            return sb.toString();
        }
    }

    private ShellUtil() {}

    public static Result run(String... argv) {
        return run(15, argv);
    }

    public static Result run(int timeoutSeconds, String... argv) {
        Process p = null;
        try {
            p = new ProcessBuilder(argv).redirectErrorStream(false).start();
            final StringBuilder out = new StringBuilder();
            final StringBuilder err = new StringBuilder();
            ReaderThread outReader = new ReaderThread(
                    new BufferedReader(new InputStreamReader(
                            p.getInputStream(), StandardCharsets.UTF_8)), out);
            ReaderThread errReader = new ReaderThread(
                    new BufferedReader(new InputStreamReader(
                            p.getErrorStream(), StandardCharsets.UTF_8)), err);
            outReader.start();
            errReader.start();
            joinReader(outReader, timeoutSeconds);
            joinReader(errReader, Math.max(2, timeoutSeconds / 2));
            boolean done = p.waitFor(timeoutSeconds + 2, TimeUnit.SECONDS);
            if (!done) {
                p.destroyForcibly();
                return new Result(-2, out.toString(), err + "\n[timeout]");
            }
            return new Result(p.exitValue(), out.toString(), err.toString());
        } catch (IOException | InterruptedException ex) {
            if (p != null) {
                p.destroyForcibly();
            }
            return new Result(-1, "", ex.toString());
        }
    }

    public static Result su(String script) {
        return run("su", "-c", script);
    }

    public static boolean haveRoot() {
        Result r = run("su", "-c", "id");
        return r.code == 0 && r.output.toLowerCase().contains("uid=0");
    }

    /** 把一段多行脚本写到临时文件后交给 root 执行，避免命令行转义问题。 */
    public static Result suScript(String script) {
        File tmp = null;
        try {
            tmp = File.createTempFile("v6free_", ".sh");
            java.nio.file.Files.write(tmp.toPath(), script.getBytes(StandardCharsets.UTF_8));
            return su("sh '" + tmp.getAbsolutePath() + "' 2>&1");
        } catch (IOException ex) {
            return new Result(-1, "", ex.toString());
        } finally {
            if (tmp != null) {
                tmp.delete();
            }
        }
    }

    public static String readFile(String path) {
        File f = new File(path);
        if (!f.canRead()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        try (InputStream in = new FileInputStream(f);
             BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                sb.append(line).append('\n');
            }
        } catch (IOException ignored) {
        }
        return sb.toString();
    }

    public static List<String> readLines(String path) {
        List<String> lines = new ArrayList<>();
        File f = new File(path);
        if (!f.canRead()) {
            return lines;
        }
        try (InputStream in = new FileInputStream(f);
             BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                lines.add(line);
            }
        } catch (IOException ignored) {
        }
        return lines;
    }

    private static void joinReader(ReaderThread reader, int timeoutSeconds) {
        try {
            reader.join(timeoutSeconds * 1000L);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private static final class ReaderThread extends Thread {
        private final BufferedReader reader;
        private final StringBuilder sb;

        ReaderThread(BufferedReader reader, StringBuilder sb) {
            super("v6free-shell-read");
            this.reader = reader;
            this.sb = sb;
        }

        @Override
        public void run() {
            try {
                String s;
                while ((s = reader.readLine()) != null) {
                    sb.append(s).append('\n');
                }
            } catch (IOException ignored) {
            }
        }
    }
}
