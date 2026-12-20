/*
 * Copyright 2026 Stephane Bury
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package be.stef.arcana.explorer;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Gathers the files of one Explorer selection: for a menu entry, Explorer
 * starts one program per selected file. The first one takes a lock file
 * (in the temporary folder) and listens on a local port (written next to
 * the lock); the others send it their file and stop. The first one shows its
 * window at once and keeps listening in a thread until no file arrived for a
 * moment: each file received is given to the window, then the end of the
 * selection.
 *
 * @author Stef
 * @since 1.3.0
 */
final class SelectionCollector {

    /** The first one always listens this long (the other programs are starting). */
    private static final int FIRST_WAIT = 1500;
    /** Then it stops after this long without a new file. */
    private static final int QUIET = 800;
    /** And never listens longer than this. */
    private static final int MAX_WAIT = 15000;
    /** How long another program looks for the port. */
    private static final int CONNECT_WAIT = 4000;

    /** Receives the selection (called from the listening thread). */
    interface Listener {
        /** Another file of the selection. */
        void added(File file);

        /** The selection is complete. */
        void done();
    }

    private SelectionCollector() {
    }

    /**
     * @param mine     the file given to this program
     * @param name     name of the lock ("add")
     * @param listener gets the other files of the selection, then the end
     * @return true when this program shows the selection (starting with
     *         {@code mine}), false when the file was handed to another one
     */
    static boolean collect(final File mine, final String name, final Listener listener) {
        final File dir = new File(System.getProperty("java.io.tmpdir"), "arcana-explorer");
        dir.mkdirs();
        final File lockFile = new File(dir, name + ".lock");
        final File portFile = new File(dir, name + ".port");
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(lockFile, "rw");
            final FileChannel ch = raf.getChannel();
            final FileLock lock = ch.tryLock();
            if (lock != null) {
                final RandomAccessFile held = raf;
                final ServerSocket server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
                final File tmp = new File(portFile.getPath() + ".tmp");
                Files.write(tmp.toPath(), String.valueOf(server.getLocalPort()).getBytes(StandardCharsets.US_ASCII));
                Files.move(tmp.toPath(), portFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
                final Thread t = new Thread(() -> {
                    try {
                        lead(mine, server, listener);
                    } finally {
                        portFile.delete();
                        try {
                            lock.release();
                            held.close();
                        } catch (final IOException ignored) {
                            // released with the program
                        }
                        listener.done();
                    }
                }, "arcana-selection");
                t.start();
                return true;
            }
            raf.close();
        } catch (final IOException e) {
            // no lock or no port: alone
            if (raf != null) {
                try {
                    raf.close();
                } catch (final IOException ignored) {
                    // nothing more
                }
            }
            listener.done();
            return true;
        }
        if (follow(mine, portFile)) return false;
        listener.done();
        return true;
    }

    private static void lead(final File mine, final ServerSocket server, final Listener listener) {
        final Set<File> files = new LinkedHashSet<File>();
        files.add(mine.getAbsoluteFile());
        try (ServerSocket srv = server) {
            final long start = System.currentTimeMillis();
            long last = start;
            while (true) {
                final long now = System.currentTimeMillis();
                final long until = Math.min(start + MAX_WAIT, Math.max(start + FIRST_WAIT, last + QUIET));
                if (now >= until) break;
                srv.setSoTimeout((int) Math.max(1, until - now));
                try (Socket s = srv.accept()) {
                    s.setSoTimeout(2000);
                    final BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                    final String line = in.readLine();
                    if (line != null && !line.isEmpty()) {
                        final File f = new File(line).getAbsoluteFile();
                        if (f.exists() && files.add(f)) listener.added(f);
                    }
                    s.getOutputStream().write('\n'); // received
                    last = System.currentTimeMillis();
                } catch (final SocketTimeoutException e) {
                    // check the time again
                } catch (final IOException e) {
                    // that program is gone: go on
                }
            }
        } catch (final IOException ignored) {
            // closing the port
        }
    }

    /** Sends {@code mine} to the first program; false if it could not be reached. */
    private static boolean follow(final File mine, final File portFile) {
        final long end = System.currentTimeMillis() + CONNECT_WAIT;
        while (System.currentTimeMillis() < end) {
            try {
                if (portFile.isFile()) {
                    final int port = Integer.parseInt(new String(Files.readAllBytes(portFile.toPath()), StandardCharsets.US_ASCII).trim());
                    try (Socket s = new Socket()) {
                        s.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 1000);
                        s.setSoTimeout(3000);
                        final OutputStream out = s.getOutputStream();
                        out.write((mine.getAbsolutePath() + "\n").getBytes(StandardCharsets.UTF_8));
                        out.flush();
                        if (s.getInputStream().read() == '\n') return true;
                    }
                }
            } catch (final IOException | NumberFormatException e) {
                // not ready yet, or gone: try again
            }
            try {
                Thread.sleep(50);
            } catch (final InterruptedException e) {
                return false;
            }
        }
        return false;
    }
}
