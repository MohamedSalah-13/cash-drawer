package com.hamza.cashdrawer.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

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
