package dev.lyn.studio;

import java.nio.file.*;

/** Started by {@link RemoteDemoTest} as a demo is, to see what the process and the system hold back by themselves. */
public final class DemoProbe {
    public static void main(String[] args) { probe(System.out, args); }

    static void probe(java.io.PrintStream out, String... args) {
        for (String what : args) {
            String kind = what.substring(0, what.indexOf(':')), of = what.substring(kind.length() + 1), said;
            try {
                if (kind.equals("read")) said = new String(Files.readAllBytes(Paths.get(of)), "UTF-8");
                else if (kind.equals("property")) said = System.getProperty(of);
                else if (kind.equals("env")) said = String.join(",", System.getenv().keySet());
                else {
                    if (kind.equals("write")) Files.write(Paths.get(of), new byte[] { 1 });
                    else if (kind.equals("connect")) new java.net.Socket("127.0.0.1", Integer.parseInt(of)).close();
                    else new ProcessBuilder(of).start().waitFor();
                    said = "done";
                }
            } catch (Exception e) {
                said = " refused, " + e.toString().replace('\n', ' ');
            }
            out.println(kind + ": " + said);
        }
    }
}
