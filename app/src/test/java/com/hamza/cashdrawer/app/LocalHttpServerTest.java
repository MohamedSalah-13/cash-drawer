package com.hamza.cashdrawer.app;

import com.hamza.cashdrawer.core.DrawerConfig;
import com.hamza.cashdrawer.core.DrawerException;
import com.hamza.cashdrawer.core.DrawerKick;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocalHttpServerTest {

    private static final String TOKEN = "s3cret-token";

    @TempDir
    Path folder;

    private final List<String> opened = new ArrayList<>();
    private final List<String> references = new ArrayList<>();
    private final List<Long> asked = new ArrayList<>();
    private DrawerException refusal;
    private LocalHttpServer door;
    private final HttpClient client = HttpClient.newHttpClient();

    @BeforeEach
    void openTheDoor() throws Exception {
        door = new LocalHttpServer(0, TOKEN, (reason, reference, at) -> {
            if (refusal != null) {
                throw refusal;
            }
            opened.add(reason);
            references.add(reference);
            asked.add(at);
        }, () -> DrawerConfig.Type.NETWORK);
    }

    @AfterEach
    void shutTheDoor() {
        door.close();
    }

    @Test
    void theAddressTheSettingsCopyOpensTheDrawer() throws Exception {
        long before = System.nanoTime();
        HttpResponse<String> answer = get(LocalHttpServer.openAddress(door.port(), TOKEN));
        long after = System.nanoTime();
        assertEquals(200, answer.statusCode());
        assertEquals("{\"opened\":true}", answer.body());
        assertEquals(List.of(DrawerService.REASON_HTTP), opened);
        assertTrue(asked.getFirst() - before >= 0 && after - asked.getFirst() >= 0, "asked as the request arrived");
    }

    @Test
    void aRequestIsTimedAsItArrivesNotWhenAWorkerIsFreeForIt() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        List<Long> times = Collections.synchronizedList(new ArrayList<>());
        try (LocalHttpServer slow = new LocalHttpServer(0, TOKEN, (reason, reference, at) -> {
            times.add(at);
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        })) {
            List<CompletableFuture<HttpResponse<String>>> answers = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                answers.add(client.sendAsync(HttpRequest.newBuilder(URI.create(LocalHttpServer.openAddress(slow.port(), TOKEN)))
                        .GET().build(), HttpResponse.BodyHandlers.ofString()));
            }
            // Both workers are opening; the third request waits for one.
            while (times.size() < 2) {
                Thread.sleep(10);
            }
            Thread.sleep(300);
            long released = System.nanoTime();
            release.countDown();
            for (CompletableFuture<HttpResponse<String>> answer : answers) {
                assertEquals(200, answer.get(10, TimeUnit.SECONDS).statusCode());
            }
            long waited = TimeUnit.NANOSECONDS.toMillis(released - times.get(2));
            assertTrue(waited >= 250, "the third was timed " + waited + " ms before the workers were free");
        }
    }

    @Test
    void aPostWithTheTokenInItsHeaderOpensTheDrawer() throws Exception {
        HttpResponse<String> answer = client.send(HttpRequest.newBuilder(at("/open"))
                .header(LocalHttpServer.TOKEN_HEADER, TOKEN).POST(HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, answer.statusCode());
        assertEquals(1, opened.size());
    }

    @Test
    void noTokenOrAWrongOneOpensNothing() throws Exception {
        assertEquals(403, get(at("/open").toString()).statusCode());
        HttpResponse<String> wrong = get(at("/open?token=guess").toString());
        assertEquals(403, wrong.statusCode());
        assertTrue(wrong.body().contains("TOKEN"));
        assertTrue(opened.isEmpty());
    }

    @Test
    void theInvoiceAProgramNamesReachesTheLog() throws Exception {
        assertEquals(200, get(at("/open?token=" + TOKEN + "&reason=INV-1234").toString()).statusCode());
        assertEquals(200, get(at("/open?ref=%D9%81%D8%A7%D8%AA%D9%88%D8%B1%D8%A9+7&token=" + TOKEN).toString()).statusCode());
        assertEquals(200, get(at("/open?token=" + TOKEN).toString()).statusCode());
        assertEquals(200, get(at("/open?reason=&ref=INV-6&token=" + TOKEN).toString()).statusCode());
        assertEquals(List.of("INV-1234", "فاتورة 7", "", "INV-6"), references, "an empty reason does not hide the ref");
        assertEquals(List.of(DrawerService.REASON_HTTP, DrawerService.REASON_HTTP, DrawerService.REASON_HTTP,
                DrawerService.REASON_HTTP), opened, "the report counts them as a web program's");
    }

    @Test
    void theRootIsAPageForWhoeverLinksAProgramAndItOpensNothing() throws Exception {
        HttpResponse<String> page = get(at("/").toString());
        assertEquals(200, page.statusCode());
        assertTrue(page.headers().firstValue("Content-Type").orElse("").startsWith("text/html"));
        assertTrue(page.body().contains("http://127.0.0.1:" + door.port() + "/open"), page.body());
        assertTrue(page.body().contains(Messages.text("settings.connection.NETWORK")));
        assertTrue(!page.body().contains(TOKEN), "the page is read by anyone at the computer");
        assertTrue(opened.isEmpty());
    }

    @Test
    void thePageIsNoOtherSitesToReadOrToFrameAndRunsOnlyItsOwnScript() throws Exception {
        HttpResponse<String> page = get(at("/").toString());
        assertEquals("", page.headers().firstValue("Access-Control-Allow-Origin").orElse(""));
        String policy = page.headers().firstValue("Content-Security-Policy").orElse("");
        assertTrue(policy.contains("default-src 'none'") && policy.contains("frame-ancestors 'none'"), policy);
        String nonce = policy.replaceAll(".*script-src 'nonce-([^']+)'.*", "$1");
        assertTrue(page.body().contains("<script nonce=\"" + nonce + "\">"), policy);
        assertNotEquals(policy, get(at("/").toString()).headers().firstValue("Content-Security-Policy").orElse(""));
        String foreign = raw("GET / HTTP/1.1\r\nHost: drawer.attacker.example\r\nConnection: close\r\n\r\n");
        assertTrue(foreign.startsWith("HTTP/1.1 403"), foreign);
        assertEquals("&lt;a href=&quot;x&quot;&gt;&amp;", WebPage.escaped("<a href=\"x\">&"));
    }

    @Test
    void aBrowsersQuestionIsAllowedAndOpensNothing() throws Exception {
        HttpResponse<String> answer = client.send(HttpRequest.newBuilder(at("/open?token=" + TOKEN))
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(204, answer.statusCode());
        assertEquals("*", answer.headers().firstValue("Access-Control-Allow-Origin").orElse(""));
        assertEquals("true", answer.headers().firstValue("Access-Control-Allow-Private-Network").orElse(""));
        assertTrue(answer.headers().firstValue("Access-Control-Allow-Headers").orElse("").contains(LocalHttpServer.TOKEN_HEADER));
        assertTrue(opened.isEmpty());
    }

    @Test
    void statusAnswersWithoutATokenAndOpensNothing() throws Exception {
        HttpResponse<String> answer = get(at("/status").toString());
        assertEquals(200, answer.statusCode());
        assertEquals("{\"running\":true}", answer.body());
        assertTrue(opened.isEmpty());
    }

    @Test
    void aDrawerThatDoesNotOpenIsSaidWithItsReason() throws Exception {
        refusal = new DrawerException(DrawerException.Reason.PRINTER_REFUSED, "XP-80C");
        HttpResponse<String> failed = get(LocalHttpServer.openAddress(door.port(), TOKEN));
        assertEquals(502, failed.statusCode());
        assertEquals("{\"opened\":false,\"error\":\"PRINTER_REFUSED\"}", failed.body());
    }

    @Test
    void aRequestUnderAnotherSitesNameIsRefusedThoughItCarriesTheToken() throws Exception {
        // What a site does that points a name of its own at 127.0.0.1: the address is ours, the Host is its.
        String answer = raw("GET /open?token=" + TOKEN + " HTTP/1.1\r\nHost: drawer.attacker.example:" + door.port()
                + "\r\nConnection: close\r\n\r\n");
        assertTrue(answer.startsWith("HTTP/1.1 403"), answer);
        assertTrue(opened.isEmpty());

        String byName = raw("GET /status HTTP/1.1\r\nHost: localhost:" + door.port() + "\r\nConnection: close\r\n\r\n");
        assertTrue(byName.startsWith("HTTP/1.1 200"), byName);
    }

    @Test
    void anUnknownPathOrMethodOpensNothing() throws Exception {
        assertEquals(404, get(at("/shutdown?token=" + TOKEN).toString()).statusCode());
        assertEquals(405, client.send(HttpRequest.newBuilder(at("/open?token=" + TOKEN)).DELETE().build(),
                HttpResponse.BodyHandlers.ofString()).statusCode());
        assertTrue(opened.isEmpty());
    }

    @Test
    void theDoorListensOnThisComputerAlone() throws Exception {
        try (ServerSocket probe = new ServerSocket()) {
            // The port is free on every other address of this computer: the door took loopback only.
            probe.bind(new java.net.InetSocketAddress(java.net.InetAddress.getLocalHost(), door.port()));
        } catch (IOException e) {
            // A computer whose only address is loopback: nothing more to show.
            assertTrue(java.net.InetAddress.getLocalHost().isLoopbackAddress(), e.getMessage());
        }
    }

    @Test
    void aDoorIsNotOpenedWithoutATokenAndATakenPortIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new LocalHttpServer(0, " ", (reason, reference, at) -> { }));
        assertThrows(IOException.class, () -> new LocalHttpServer(door.port(), TOKEN, (reason, reference, at) -> { }));
        assertNotEquals(LocalHttpServer.newToken(), LocalHttpServer.newToken());
        assertEquals(36, LocalHttpServer.newToken().length());
    }

    @Test
    void theDoorsSettingsComeBackAndADoorWithNoTokenServesNothing() throws Exception {
        DrawerConfig drawer = new DrawerConfig(DrawerConfig.Type.PRINTER, "XP-80C", "", 0, "", 0, DrawerKick.standard());
        Path file = folder.resolve("settings.properties");
        new Settings(drawer, "", false, "", "", new Settings.Web(true, 18000, "abc")).save(file);
        assertEquals(new Settings.Web(true, 18000, "abc"), Settings.load(file).web());
        assertTrue(Settings.load(file).web().serves());
        assertEquals(false, Settings.defaults().web().serves());
        assertEquals(false, new Settings.Web(true, 0, "").serves());
        assertEquals(LocalHttpServer.DEFAULT_PORT, new Settings.Web(true, 0, "").port());
    }

    private URI at(String path) {
        return URI.create("http://127.0.0.1:" + door.port() + path);
    }

    private HttpResponse<String> get(String address) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(address)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private String raw(String request) throws Exception {
        try (Socket socket = new Socket("127.0.0.1", door.port())) {
            OutputStream out = socket.getOutputStream();
            out.write(request.getBytes(StandardCharsets.US_ASCII));
            out.flush();
            InputStream in = socket.getInputStream();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
