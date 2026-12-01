package com.hamza.cashdrawer.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConnectionsTest {

    @Test
    void aNetworkPrinterReceivesTheCommandAndNothingElse() throws Exception {
        try (ServerSocket printer = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            CompletableFuture<byte[]> received = CompletableFuture.supplyAsync(() -> {
                try (Socket socket = printer.accept(); InputStream in = socket.getInputStream()) {
                    return in.readAllBytes();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
            new DrawerConfig(DrawerConfig.Type.NETWORK, "", "127.0.0.1", printer.getLocalPort(), "", 0,
                    DrawerKick.standard()).open();
            assertArrayEquals(DrawerKick.standard().command(), received.get(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void aNetworkPrinterThatIsNotThereIsRefusedWithItsAddress() throws Exception {
        int free;
        try (ServerSocket probe = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            free = probe.getLocalPort();
        }
        DrawerException refused = assertThrows(DrawerException.class,
                () -> new NetworkConnection("127.0.0.1", free).send(DrawerKick.standard().command()));
        assertEquals(DrawerException.Reason.NETWORK_FAILED, refused.reason());
        assertEquals("127.0.0.1:" + free, refused.target());
    }

    @Test
    void aSettingThatNamesNothingIsRefusedBeforeAnythingIsTouched() {
        byte[] command = DrawerKick.standard().command();
        assertEquals(DrawerException.Reason.NO_PRINTER,
                assertThrows(DrawerException.class, () -> new SpoolerConnection(" ").send(command)).reason());
        assertEquals(DrawerException.Reason.NO_HOST,
                assertThrows(DrawerException.class, () -> new NetworkConnection("", 0).send(command)).reason());
        assertEquals(DrawerException.Reason.NO_SERIAL_PORT,
                assertThrows(DrawerException.class, () -> new SerialConnection("", 0).send(command)).reason());
    }

    @Test
    void theSerialCommandIsGivenItsTimeOnTheWire() {
        // ESC p at 9600 baud: 5 bytes of 10 bits, 50 bits, 5.2 ms - rounded up so the last bit is never cut.
        assertEquals(6, SerialConnection.lineMillis(5, 9600));
        assertEquals(1, SerialConnection.lineMillis(5, 115200));
        assertEquals(1, SerialConnection.lineMillis(1, 9600 * 2));
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void aPrinterWindowsDoesNotHaveIsNotFound() {
        DrawerException refused = assertThrows(DrawerException.class,
                () -> new SpoolerConnection("no such printer 7f3a").send(DrawerKick.standard().command()));
        assertEquals(DrawerException.Reason.PRINTER_NOT_FOUND, refused.reason());
    }

    // ---- a pulse of the port's lines ----

    /** A port that writes down what is done to it, and refuses the step it is told to. */
    private static final class Port implements SerialConnection.Lines {
        final List<String> done = new ArrayList<>();
        int refusedSet = -1;
        boolean opens = true;
        private int sets;

        @Override
        public boolean set(boolean dtr, boolean rts) {
            done.add((dtr ? "DTR" : "-") + "/" + (rts ? "RTS" : "-"));
            return sets++ != refusedSet;
        }

        @Override
        public boolean open() {
            done.add("open");
            return opens;
        }

        @Override
        public void close() {
            done.add("close");
        }
    }

    @Test
    void aPulseRaisesItsOwnLineForItsTimeAndNeverWhileThePortOpens() throws Exception {
        Port port = new Port();
        SerialConnection.pulse(port, SerialConnection.Opening.DTR, 120, "COM3", millis -> port.done.add("wait " + millis));
        assertEquals(List.of("-/-", "open", "DTR/-", "wait 120", "-/-", "close"), port.done);

        Port other = new Port();
        SerialConnection.pulse(other, SerialConnection.Opening.RTS, 50, "COM3", millis -> other.done.add("wait " + millis));
        assertEquals(List.of("-/-", "open", "-/RTS", "wait 50", "-/-", "close"), other.done);
    }

    @Test
    void aPulseThatFailsIsRefusedAndThePortIsClosed() {
        for (int step = 0; step < 3; step++) {
            Port port = new Port();
            port.refusedSet = step;
            assertEquals(DrawerException.Reason.SERIAL_FAILED, assertThrows(DrawerException.class,
                    () -> SerialConnection.pulse(port, SerialConnection.Opening.DTR, 1, "COM3", millis -> { })).reason());
            assertEquals(port.done.contains("open"), port.done.contains("close"), "opened is closed: " + port.done);
        }
        Port shut = new Port();
        shut.opens = false;
        assertEquals(DrawerException.Reason.SERIAL_FAILED, assertThrows(DrawerException.class,
                () -> SerialConnection.pulse(shut, SerialConnection.Opening.DTR, 1, "COM3", millis -> { })).reason());
        assertEquals(List.of("-/-", "open"), shut.done);
    }

    // ---- one at a time ----

    @Test
    void aPortAnotherProgramHasIsTriedAgainForLongerThanAQuestionHoldsIt() {
        List<Long> waits = new ArrayList<>();
        int[] tries = {0};
        assertTrue(SerialConnection.opened(() -> ++tries[0] == 4, () -> SerialConnection.BUSY, waits::add));
        assertEquals(3, waits.size());

        waits.clear();
        assertFalse(SerialConnection.opened(() -> false, () -> SerialConnection.BUSY, waits::add), "in use for good");
        long waited = waits.stream().mapToLong(Long::longValue).sum();
        assertTrue(waited > 1000 && waited < 2000, "a question holds the port for a second; waited " + waited);

        waits.clear();
        assertFalse(SerialConnection.opened(() -> false, () -> 2, waits::add));
        assertEquals(List.of(), waits, "a port that is not there is said at once");
    }

    /** Everything that uses a port or a printer waits for whoever has it, in whatever case its name is written. */
    @Test
    void whatUsesAPortOrAPrinterWaitsItsTurn() throws Exception {
        byte[] bytes = DrawerKick.standard().command();
        waitsFor("COM250", () -> new SerialConnection("com250", 0).send(bytes));
        waitsFor("COM250", () -> new SerialConnection("COM250", 0).ask(bytes));
        waitsFor("COM250", () -> new SerialConnection("COM250", 0, SerialConnection.Opening.DTR, 1).send(bytes));
        int free;
        try (ServerSocket probe = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            free = probe.getLocalPort();
        }
        waitsFor("127.0.0.1:" + free, () -> new NetworkConnection("127.0.0.1", free).send(bytes));
        waitsFor("127.0.0.1:" + free, () -> new NetworkConnection("127.0.0.1", free).ask(bytes));
        assertFalse(Turns.of("COM250").isLocked(), "a failure gives the turn back");
        assertFalse(Turns.of("COM250") == Turns.of("COM251"), "and no port waits for another");
    }

    private interface Use {
        void it() throws DrawerException;
    }

    private static void waitsFor(String place, Use use) throws Exception {
        ReentrantLock turn = Turns.of(place);
        CompletableFuture<DrawerException> failure = new CompletableFuture<>();
        Thread user = new Thread(() -> {
            try {
                use.it();
                failure.complete(null);
            } catch (DrawerException e) {
                failure.complete(e);
            } catch (Throwable e) {
                failure.completeExceptionally(e);
            }
        });
        user.setDaemon(true);
        assertTrue(turn.tryLock(5, TimeUnit.SECONDS), "the turn was not given back");
        try {
            user.start();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!turn.hasQueuedThread(user) && !failure.isDone() && System.nanoTime() < deadline) {
                Thread.sleep(5);
            }
            assertTrue(turn.hasQueuedThread(user), place);
        } finally {
            turn.unlock();
        }
        assertInstanceOf(DrawerException.class, failure.get(10, TimeUnit.SECONDS), "there is nothing there to open");
        user.join(5000);
    }

    @Test
    void anOpeningWaitsForAQuestionToANetworkPrinterAndIsThenTaken() throws Exception {
        try (ServerSocket printer = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            printer.setSoTimeout(5000);
            NetworkConnection connection = new NetworkConnection("127.0.0.1", printer.getLocalPort());
            CompletableFuture<byte[]> answer = CompletableFuture.supplyAsync(() -> {
                try {
                    return connection.ask(DrawerStatus.question());
                } catch (DrawerException e) {
                    throw new IllegalStateException(e);
                }
            });
            try (Socket asked = printer.accept()) {
                asked.getInputStream().readNBytes(3);
                CompletableFuture<Void> opening = CompletableFuture.runAsync(() -> {
                    try {
                        connection.send(DrawerKick.standard().command());
                    } catch (DrawerException e) {
                        throw new IllegalStateException(e);
                    }
                });
                ReentrantLock turn = Turns.of("127.0.0.1:" + printer.getLocalPort());
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (!turn.hasQueuedThreads() && !opening.isDone() && System.nanoTime() < deadline) {
                    Thread.sleep(5);
                }
                assertFalse(opening.isDone(), "the printer still has the question");
                asked.getOutputStream().write(0x12);
                assertArrayEquals(new byte[]{0x12}, answer.get(5, TimeUnit.SECONDS));
                try (Socket opened = printer.accept()) {
                    opened.setSoTimeout(5000);
                    assertArrayEquals(DrawerKick.standard().command(), opened.getInputStream().readAllBytes());
                }
                opening.get(5, TimeUnit.SECONDS);
            }
        }
    }

    // ---- the drawer's state ----

    @Test
    void aPrinterIsAskedForTheDrawersLineAndItsAnswerIsRead() throws Exception {
        assertEquals(DrawerStatus.Line.HIGH, asked(new byte[]{0x16}));
        assertEquals(DrawerStatus.Line.LOW, asked(new byte[]{0x12}));
        assertEquals(DrawerStatus.Line.HIGH, asked(new byte[]{0x00, 0x1E}), "a stray byte first, and the printer offline");
    }

    @Test
    void aPrinterThatDoesNotAnswerOrAnswersSomethingElseSaysNoState() {
        for (byte[] answer : new byte[][]{{}, {0x00}, {(byte) 0xFF}, {0x10, 0x04}}) {
            assertEquals(DrawerException.Reason.NO_STATUS,
                    assertThrows(DrawerException.class, () -> asked(answer)).reason(), java.util.Arrays.toString(answer));
        }
    }

    @Test
    void onlyAWayThatAnswersIsAsked() {
        DrawerKick star = new DrawerKick(DrawerKick.Pin.TWO, 50, DrawerKick.Language.STAR, "");
        assertTrue(config(DrawerConfig.Type.NETWORK, DrawerKick.standard(), SerialConnection.Opening.DATA).answersStatus());
        assertTrue(config(DrawerConfig.Type.SERIAL, DrawerKick.standard(), SerialConnection.Opening.DATA).answersStatus());
        assertFalse(config(DrawerConfig.Type.PRINTER, DrawerKick.standard(), SerialConnection.Opening.DATA).answersStatus());
        assertFalse(config(DrawerConfig.Type.SERIAL, DrawerKick.standard(), SerialConnection.Opening.DTR).answersStatus());
        assertFalse(config(DrawerConfig.Type.NETWORK, star, SerialConnection.Opening.DATA).answersStatus());
        assertEquals(DrawerException.Reason.NO_STATUS, assertThrows(DrawerException.class, () ->
                config(DrawerConfig.Type.PRINTER, DrawerKick.standard(), SerialConnection.Opening.DATA).drawerLine()).reason());
    }

    private static DrawerConfig config(DrawerConfig.Type type, DrawerKick kick, SerialConnection.Opening opening) {
        return new DrawerConfig(type, "XP-80C", "127.0.0.1", 9, "COM3", 0, kick, opening);
    }

    /** What a printer that answers {@code answer} to DLE EOT 1 is read as. */
    private static DrawerStatus.Line asked(byte[] answer) throws Exception {
        try (ServerSocket printer = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            CompletableFuture<byte[]> question = CompletableFuture.supplyAsync(() -> {
                try (Socket socket = printer.accept()) {
                    byte[] asked = socket.getInputStream().readNBytes(3);
                    socket.getOutputStream().write(answer);
                    socket.getOutputStream().flush();
                    return asked;
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
            try {
                return new DrawerConfig(DrawerConfig.Type.NETWORK, "", "127.0.0.1", printer.getLocalPort(), "", 0,
                        DrawerKick.standard()).drawerLine();
            } finally {
                assertArrayEquals(new byte[]{0x10, 0x04, 0x01}, question.get(5, TimeUnit.SECONDS));
            }
        }
    }

    // ---- a printer's state in Windows ----

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void aPrinterWindowsDoesNotHaveHasNoState() {
        assertTrue(PrinterState.of("no such printer 7f3a").isEmpty());
        assertTrue(PrinterState.of(" ").isEmpty());
        for (String name : Printers.names()) {
            PrinterState.of(name).ifPresent(state -> assertFalse(state.driver().isEmpty(), name));
        }
    }

    @Test
    void aPrintersTroubleIsSaidInWords() {
        assertEquals("ready", new PrinterState("P", "D", 3, "USB001", 0, 0, 0).says());
        assertEquals("paused, paper out", new PrinterState("P", "D", 3, "USB001", 0, 0x11, 0).says());
        assertEquals("offline, set to \"use printer offline\"", new PrinterState("P", "D", 3, "USB001", 0, 0x80, 0x400).says());
    }

    @Test
    void aConfigAnswersItsOwnKindOfConnectionAndFillsItsDefaults() {
        DrawerConfig unset = DrawerConfig.unset();
        assertInstanceOf(SpoolerConnection.class, unset.connection());
        assertEquals(NetworkConnection.DEFAULT_PORT, unset.port());
        assertEquals(SerialConnection.DEFAULT_BAUD, unset.baud());
        assertInstanceOf(SerialConnection.class,
                new DrawerConfig(DrawerConfig.Type.SERIAL, null, null, 0, "COM3", 0, DrawerKick.standard()).connection());
        assertEquals(DrawerConfig.Type.PRINTER, DrawerConfig.Type.named("bluetooth"));
    }
}
