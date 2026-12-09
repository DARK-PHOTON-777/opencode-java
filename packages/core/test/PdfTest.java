package opencode.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Upstream core/test/pdf.test.ts. */
class PdfTest {
    // Generated with pypdf: `-owner` files have only an owner password (permissions-only), `-user` files need "secret".
    private static byte[] fixture(String name) throws Exception {
        for (String base : new String[] {"packages/core/test/fixtures/pdf", "opencode/packages/core/test/fixtures/pdf"}) {
            Path p = Path.of(base, name + ".pdf");
            if (Files.exists(p)) return Files.readAllBytes(p);
        }
        throw new java.io.FileNotFoundException(name);
    }

    private static String latin1(byte[] b) {
        return new String(b, StandardCharsets.ISO_8859_1);
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.ISO_8859_1);
    }

    @Nested
    @DisplayName("Pdf.needsPassword")
    class NeedsPassword {
        @ParameterizedTest(name = "opens {0} without a password")
        @ValueSource(strings = {"plain", "owner-rc40", "owner-rc4", "owner-aes128", "owner-aes256-r5", "owner-aes256"})
        @DisplayName("opens %s without a password")
        void opens(String name) throws Exception {
            assertThat(Pdf.needsPassword(fixture(name))).isFalse();
        }

        @ParameterizedTest(name = "needs a password for {0}")
        @ValueSource(strings = {"user-rc40", "user-rc4", "user-aes128", "user-aes256-r5", "user-aes256"})
        @DisplayName("needs a password for %s")
        void needs(String name) throws Exception {
            assertThat(Pdf.needsPassword(fixture(name))).isTrue();
        }

        private String literal(byte[] bytes) {
            StringBuilder sb = new StringBuilder("(");
            for (byte x : bytes) {
                int b = x & 0xff;
                if (b == 0x28 || b == 0x29 || b == 0x5c) sb.append('\\').append((char) b);
                else if (b >= 0x20 && b < 0x7f) sb.append((char) b);
                else sb.append('\\').append(String.format("%3s", Integer.toOctalString(b)).replace(' ', '0'));
            }
            return sb.append(")").toString();
        }

        private byte[] rewrite(String name) throws Exception {
            Matcher m = Pattern.compile("/([OU]) <([0-9a-f]+)>").matcher(latin1(fixture(name)));
            StringBuilder out = new StringBuilder();
            while (m.find()) {
                String rep = "/" + m.group(1) + " " + literal(HexFormat.of().parseHex(m.group(2)));
                m.appendReplacement(out, Matcher.quoteReplacement(rep));
            }
            m.appendTail(out);
            return bytes(out.toString());
        }

        @Test
        @DisplayName("reads the password hashes from literal strings")
        void literalStrings() throws Exception {
            // Rewrite the hex /O and /U strings as literal strings with escapes, as other writers store them.
            assertThat(Pdf.needsPassword(rewrite("owner-rc4"))).isFalse();
            assertThat(Pdf.needsPassword(rewrite("user-rc4"))).isTrue();
        }

        @Test
        @DisplayName("needs a password for public-key encryption")
        void publicKey() throws Exception {
            String pdf = latin1(fixture("owner-rc4")).replace("/Standard", "/Adobe.PubSec");
            assertThat(Pdf.needsPassword(bytes(pdf))).isTrue();
        }

        @Test
        @DisplayName("leaves a PDF whose encryption dictionary it cannot find to the provider")
        void missingDict() {
            String pdf = "%PDF-1.4\n1 0 obj<</Type/Catalog>>endobj\ntrailer<</Root 1 0 R/Encrypt 3 0 R>>\n%%EOF\n";
            assertThat(Pdf.needsPassword(pdf.getBytes(StandardCharsets.UTF_8))).isFalse();
        }

        @Test
        @DisplayName("ignores non-array /ID entries after the trailer")
        void nonArrayId() throws Exception {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            out.write(fixture("owner-aes128"));
            out.write("\n99 0 obj\n<< /Type /StructElem /S /P /ID (elem-1) >>\nendobj\n".getBytes(StandardCharsets.UTF_8));
            assertThat(Pdf.needsPassword(out.toByteArray())).isFalse();
        }
    }
}
