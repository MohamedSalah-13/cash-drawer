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
