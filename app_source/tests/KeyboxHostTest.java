package com.local.ctrldeck;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;

/** Host-side tests for the pure-Java keybox validator and payload codec. */
public final class KeyboxHostTest {
    private static int passed = 0;

    public static void main(String[] args) throws Exception {
        if (args.length < 2) throw new IllegalArgumentException("usage: KeyboxHostTest <fixtureDir> <rootSpkiPin>");
        File dir = new File(args[0]);
        String pin = args[1];
        String[] pins = {pin};
        long now = System.currentTimeMillis();
        Map<String, String> empty = new HashMap<String, String>();

        String valid = read(new File(dir, "valid.xml"));
        KeyboxValidator.Result r = KeyboxValidator.validate(valid, empty, now, 1, pins);
        check("valid keybox accepted", r.valid && "VALID".equals(r.reason)
                && r.serial.matches("[0-9a-f]+")
                && r.subject.toUpperCase(java.util.Locale.US).contains("TEE"), r.reason + ":" + r.detail);
        check("strongBox false for TEE leaf", !r.strongBox, "strongBox=" + r.strongBox);
        long expiry = r.minNotAfter;
        check("sha256 is 64 hex", r.sha256.matches("[0-9a-f]{64}"), r.sha256);

        KeyboxValidator.Result revoked = KeyboxValidator.validate(valid, rev(r.serial, "KEY_COMPROMISE"), now, 1, pins);
        check("revoked leaf rejected", !revoked.valid && "REVOKED".equals(revoked.reason)
                && "KEY_COMPROMISE".equals(revoked.detail), revoked.reason + ":" + revoked.detail);

        String decimalMap = r.serial;
        Map<String, String> dec = new HashMap<String, String>();
        dec.put(new java.math.BigInteger(decimalMap, 16).toString(10), "KEY_COMPROMISE");
        KeyboxValidator.Result revokedDec = KeyboxValidator.validate(valid, dec, now, 1, pins);
        check("revoked decimal serial rejected", !revokedDec.valid && "REVOKED".equals(revokedDec.reason),
                revokedDec.reason);

        KeyboxValidator.Result expired = KeyboxValidator.validate(valid, empty, expiry + 1000L, 1, pins);
        check("expired keybox rejected", !expired.valid && "EXPIRED".equals(expired.reason), expired.reason);

        KeyboxValidator.Result soon = KeyboxValidator.validate(valid, empty, expiry - 12L * 3600000L, 1, pins);
        check("near expiry rejected below minValidityDays", !soon.valid && "SOON".equals(soon.reason), soon.reason);

        KeyboxValidator.Result unverified = KeyboxValidator.validate(valid, null, now, 1, pins);
        check("unverified revocation still valid but flagged", unverified.valid && unverified.unverifiedRevocation,
                unverified.reason);

        String mismatch = read(new File(dir, "mismatch.xml"));
        KeyboxValidator.Result mm = KeyboxValidator.validate(mismatch, empty, now, 1, pins);
        check("private key mismatch rejected", !mm.valid && "KEY_MISMATCH".equals(mm.reason), mm.reason + ":" + mm.detail);

        String software = read(new File(dir, "software.xml"));
        KeyboxValidator.Result sw = KeyboxValidator.validate(software, empty, now, 1, pins);
        check("software attestation root rejected", !sw.valid && "SOFTWARE_ROOT".equals(sw.reason), sw.reason);

        KeyboxValidator.Result wrongPin = KeyboxValidator.validate(valid, empty, now, 1, new String[]{"00"});
        check("unpinned root rejected", !wrongPin.valid && "ROOT".equals(wrongPin.reason), wrongPin.reason);

        KeyboxValidator.Result html = KeyboxValidator.validate("<html><body>404</body></html>", empty, now, 1, pins);
        check("html rejected", !html.valid && "XML".equals(html.reason), html.reason);

        KeyboxValidator.Result truncated = KeyboxValidator.validate(valid.substring(0, valid.length() / 2), empty, now, 1, pins);
        check("truncated xml rejected", !truncated.valid && "XML".equals(truncated.reason), truncated.reason);

        KeyboxValidator.Result emptyXml = KeyboxValidator.validate("", empty, now, 1, pins);
        check("empty xml rejected", !emptyXml.valid && "XML".equals(emptyXml.reason), emptyXml.reason);

        String b64 = new String(Files.readAllBytes(new File(dir, "valid.b64").toPath()), StandardCharsets.UTF_8);
        String decodedB64 = KeyboxCodec.decode(b64.getBytes(StandardCharsets.UTF_8), "auto");
        check("base64 decode", decodedB64.contains("<AndroidAttestation>"), decodedB64.length() + " bytes");
        byte[] gz = Files.readAllBytes(new File(dir, "valid.gz").toPath());
        String decodedGz = KeyboxCodec.decode(gz, "auto");
        check("gzip decode", decodedGz.contains("<AndroidAttestation>"), decodedGz.length() + " bytes");
        byte[] zip = Files.readAllBytes(new File(dir, "valid.zip").toPath());
        String decodedZip = KeyboxCodec.decode(zip, "auto");
        check("zip decode", decodedZip.contains("<AndroidAttestation>"), decodedZip.length() + " bytes");
        String direct = KeyboxCodec.decode(valid.getBytes(StandardCharsets.UTF_8), "auto");
        check("direct xml decode", direct.contains("<AndroidAttestation>"), direct.length() + " bytes");

        boolean rejectedHttp = false;
        try {
            KeyboxDownloader.fetch("http://example.com/keybox.xml", null, 1000, 1024);
        } catch (java.io.IOException e) {
            rejectedHttp = e.getMessage() != null && e.getMessage().contains("https required");
        }
        check("downloader requires https", rejectedHttp, "http rejected");

        System.out.println("PASS: " + passed + " keybox host checks");
    }

    private static Map<String, String> rev(String serial, String reason) {
        Map<String, String> m = new HashMap<String, String>();
        m.put(String.valueOf(serial), reason);
        return m;
    }

    private static String read(File f) throws Exception {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    private static void check(String name, boolean ok, String detail) {
        if (!ok) {
            System.out.println("FAIL: " + name + " (" + detail + ")");
            System.exit(1);
        }
        passed++;
        System.out.println("ok " + name);
    }
}
