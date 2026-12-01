package com.hamza.cashdrawer.app;

import com.hamza.cashdrawer.core.DrawerConfig;

import java.security.SecureRandom;
import java.util.Base64;

/**
 * The page at the local address's root, for whoever links a web program to the drawer: how the drawer is reached, the
 * code to copy, and a button that tries it. It holds no token - the one who tries it types it.
 */
record WebPage(String html, String policy) {

    /** {@code type} is how the drawer is reached, the one thing of the settings the page says. */
    static WebPage of(int port, DrawerConfig.Type type) {
        byte[] random = new byte[16];
        new SecureRandom().nextBytes(random);
        String nonce = Base64.getEncoder().encodeToString(random);
        String origin = "http://127.0.0.1:" + port;
        String code = """
                const r = await fetch("%s/open?reason=INV-1234", {
                  method: "POST",
                  headers: { "%s": "YOUR-TOKEN" }
                });
                const { opened, error } = await r.json();""".formatted(origin, LocalHttpServer.TOKEN_HEADER);
        String html = """
                <!doctype html>
                <html lang="%s" dir="%s">
                <head>
                <meta charset="utf-8">
                <meta name="viewport" content="width=device-width, initial-scale=1">
                <title>%s</title>
                <style nonce="%s">
                body { font: 16px/1.6 "Segoe UI", Tahoma, sans-serif; max-width: 44rem; margin: 2rem auto; padding: 0 1rem; color: #1f2328; }
                h1 { font-size: 1.5rem; } h2 { font-size: 1.1rem; margin-top: 2rem; }
                pre { direction: ltr; text-align: left; background: #f6f8fa; padding: 1rem; overflow-x: auto; border-radius: 6px; }
                input, button { font: inherit; padding: .4rem .8rem; } input { direction: ltr; }
                .running { color: #1a7f37; font-weight: 600; }
                </style>
                </head>
                <body>
                <h1>%s</h1>
                <p class="running">%s</p>
                <p>%s</p>
                <h2>%s</h2>
                <p>%s</p>
                <pre id="code">%s</pre>
                <button id="copy">%s</button>
                <h2>%s</h2>
                <p><label>%s <input id="token" type="password" autocomplete="off"></label> <button id="try">%s</button></p>
                <p id="said" role="status"></p>
                <script nonce="%s">
                const said = document.getElementById("said");
                document.getElementById("copy").onclick = () =>
                  navigator.clipboard.writeText(document.getElementById("code").textContent);
                document.getElementById("try").onclick = async () => {
                  said.textContent = "...";
                  try {
                    const r = await fetch("/open?reason=page", { method: "POST",
                      headers: { "%s": document.getElementById("token").value.trim() } });
                    said.textContent = r.status + " " + await r.text();
                  } catch (e) { said.textContent = String(e); }
                };
                </script>
                </body>
                </html>
                """.formatted(Messages.arabic() ? "ar" : "en", Messages.arabic() ? "rtl" : "ltr", word("app.name"), nonce,
                word("app.name"), word("page.running"),
                escaped(Messages.text("page.connection", Messages.text("settings.connection." + type.name()))),
                word("page.link"), word("page.link.hint"), escaped(code), word("page.copy"), word("page.try"),
                word("page.token"), word("page.try.button"), nonce, LocalHttpServer.TOKEN_HEADER);
        // Nothing from anywhere else, no page around this one, and only the script and style written above.
        String policy = "default-src 'none'; script-src 'nonce-" + nonce + "'; style-src 'nonce-" + nonce
                + "'; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'";
        return new WebPage(html, policy);
    }

    private static String word(String key) {
        return escaped(Messages.text(key));
    }

    static String escaped(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
