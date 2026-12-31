package com.bletran.receiver;

import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.InputStreamReader;

/**
 * Minimal root shell helper for running privileged commands via su.
 */
public final class RootShell {

    public static final class Result {
        public final int exitCode;
        public final String stdout;
        public final String stderr;

        public Result(int exitCode, String stdout, String stderr) {
            this.exitCode = exitCode;
            this.stdout = stdout;
            this.stderr = stderr;
        }

        public boolean isSuccess() {
            return exitCode == 0;
        }
    }

    private RootShell() {
    }

    public static boolean hasRoot() {
        Result r = run("id");
        return r.isSuccess() && r.stdout.contains("uid=0");
    }

    public static Result run(String command) {
        Process process = null;
        try {
            process = Runtime.getRuntime().exec("su");
            DataOutputStream os = new DataOutputStream(process.getOutputStream());
            os.writeBytes(command + "\n");
            os.writeBytes("exit\n");
            os.flush();

            StringBuilder out = new StringBuilder();
            StringBuilder err = new StringBuilder();
            try (BufferedReader outReader = new BufferedReader(new InputStreamReader(process.getInputStream()));
                 BufferedReader errReader = new BufferedReader(new InputStreamReader(process.getErrorStream()))) {
                String line;
                while ((line = outReader.readLine()) != null) {
                    out.append(line).append('\n');
                }
                while ((line = errReader.readLine()) != null) {
                    err.append(line).append('\n');
                }
            }
            int code = process.waitFor();
            return new Result(code, out.toString().trim(), err.toString().trim());
        } catch (Exception e) {
            return new Result(-1, "", e.getMessage() != null ? e.getMessage() : e.toString());
        } finally {
            if (process != null) {
                process.destroy();
            }
        }
    }

    public static String getProp(String key) {
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"getprop", key});
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line = br.readLine();
                p.waitFor();
                return line != null ? line.trim() : "";
            }
        } catch (Exception e) {
            return "";
        }
    }
}
