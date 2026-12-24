package com.local.ctrldeck;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Validates Android keybox XML without Android-only dependencies so it can run on a host JVM.
 * Never includes private key material in results, details or exception messages.
 */
final class KeyboxValidator {
    static final String[] DEFAULT_ROOT_SPKI_SHA256 = {
        "3ee44512a1af2beb39c889490c60ea3f82e43f5d5a5532f5ab9419f676cd07ec"
    };
    private static final long DAY_MS = 86400000L;
    private static final byte[] PROBE = "ControlDeck-keybox-validate-v1".getBytes(StandardCharsets.UTF_8);
    private static final Pattern KEY_BLOCK = Pattern.compile("<Key(?:\\s[^>]*)?>(.*?)</Key>", Pattern.DOTALL);
    private static final Pattern PRIV_BLOCK = Pattern.compile("<PrivateKey(?:\\s[^>]*)?>(.*?)</PrivateKey>", Pattern.DOTALL);
    private static final Pattern CHAIN_BLOCK = Pattern.compile("<CertificateChain(?:\\s[^>]*)?>(.*?)</CertificateChain>", Pattern.DOTALL);
    private static final Pattern CERT_BLOCK = Pattern.compile("<Certificate(?:\\s[^>]*)?>(.*?)</Certificate>", Pattern.DOTALL);
    private static final Pattern DEVICE_ID = Pattern.compile("DeviceID\\s*=\\s*\"([^\"]*)\"");
    private static final Pattern PEM = Pattern.compile("-----BEGIN ([A-Z0-9 ]+)-----([\\s\\S]*?)-----END \\1-----");
    private static final byte[] OID_EC_PUBLIC_KEY = {0x06, 0x07, 0x2a, (byte) 0x86, 0x48, (byte) 0xce, 0x3d, 0x02, 0x01};
    private static final byte[] OID_RSA_ENCRYPTION = {0x06, 0x09, 0x2a, (byte) 0x86, 0x48, (byte) 0x86, (byte) 0xf7, 0x0d, 0x01, 0x01, 0x01};
    private static final byte[] OID_P256 = {0x06, 0x08, 0x2a, (byte) 0x86, 0x48, (byte) 0xce, 0x3d, 0x03, 0x01, 0x07};

    private KeyboxValidator() {}

    static final class Result {
        boolean valid;
        String reason = "INVALID";
        String detail = "";
        String deviceId = "";
        String algorithm = "";
        String serial = "";
        String subject = "";
        String issuer = "";
        String rootSubject = "";
        String sha256 = "";
        long minNotAfter;
        long daysLeft;
        String expiresUtc = "";
        boolean strongBox;
        boolean unverifiedRevocation;

        boolean hasRevocation() { return !unverifiedRevocation; }
    }

    static final class KeyEntry {
        String deviceId = "";
        String algorithm = "";
        String privateKeyPem = "";
        final List<String> certificatePems = new ArrayList<String>();
    }

    static Result validate(String xml, Map<String, String> revoked, long nowMs, int minValidityDays) {
        return validate(xml, revoked, nowMs, minValidityDays, null);
    }

    static Result validate(String xml, Map<String, String> revoked, long nowMs, int minValidityDays,
                           String[] rootSpkiPins) {
        Result out = new Result();
        if (xml == null || xml.trim().length() == 0) return fail(out, "XML", "empty");
        if (xml.length() > 4 * 1024 * 1024) return fail(out, "XML", "too large");
        out.sha256 = sha256Hex(bytes(xml));
        out.unverifiedRevocation = (revoked == null);
        String body = xml;
        int lt = body.indexOf('<');
        if (lt > 0) body = body.substring(lt);
        String upper = body.toUpperCase(Locale.US);
        if (upper.indexOf("<!DOCTYPE") >= 0 || upper.indexOf("<!ENTITY") >= 0) {
            return fail(out, "XML", "doctype rejected");
        }
        body = body.replaceAll("(?s)<!--.*?-->", "");
        if (body.indexOf("<AndroidAttestation") < 0 || body.indexOf("</AndroidAttestation>") < 0) {
            return fail(out, "XML", "missing AndroidAttestation");
        }
        List<KeyEntry> entries = parseKeyEntries(body);
        if (entries.isEmpty()) return fail(out, "NO_KEY", "no Key block");
        String[] pins = rootSpkiPins == null ? DEFAULT_ROOT_SPKI_SHA256 : rootSpkiPins;
        Result firstFail = null;
        for (KeyEntry e : entries) {
            Result r = validateEntry(e, body, revoked, nowMs, minValidityDays, pins);
            r.sha256 = out.sha256;
            r.unverifiedRevocation = (revoked == null);
            if (r.valid) return r;
            if (firstFail == null) firstFail = r;
        }
        if (firstFail == null) firstFail = fail(out, "NO_KEY", "no entry");
        return firstFail;
    }

    static List<KeyEntry> parseKeyEntries(String xml) {
        List<KeyEntry> list = new ArrayList<KeyEntry>();
        if (xml == null) return list;
        String defaultId = "";
        Matcher idAll = DEVICE_ID.matcher(xml);
        if (idAll.find()) defaultId = idAll.group(1).trim();
        Matcher km = KEY_BLOCK.matcher(xml);
        while (km.find()) {
            String kb = km.group(1);
            Matcher pm = PRIV_BLOCK.matcher(kb);
            if (!pm.find()) continue;
            Matcher cm = CHAIN_BLOCK.matcher(kb);
            if (!cm.find()) continue;
            KeyEntry e = new KeyEntry();
            e.deviceId = defaultId;
            Matcher am = Pattern.compile("algorithm\\s*=\\s*\"([^\"]*)\"").matcher(km.group(0));
            if (am.find()) e.algorithm = am.group(1).trim();
            e.privateKeyPem = stripWrapper(pm.group(1)).trim();
            Matcher certm = CERT_BLOCK.matcher(cm.group(1));
            while (certm.find()) {
                String c = stripWrapper(certm.group(1)).trim();
                if (c.length() > 0) e.certificatePems.add(c);
            }
            if (e.privateKeyPem.length() > 0 && !e.certificatePems.isEmpty()) list.add(e);
        }
        return list;
    }

    private static Result validateEntry(KeyEntry e, String xml, Map<String, String> revoked,
                                        long nowMs, int minValidityDays, String[] pins) {
        Result out = new Result();
        out.deviceId = e.deviceId == null ? "" : e.deviceId;
        out.algorithm = e.algorithm == null ? "" : e.algorithm;
        if (e.certificatePems.size() < 3) return fail(out, "CHAIN", "need at least 3 certificates");
        if (e.certificatePems.size() > 10) return fail(out, "CHAIN", "too many certificates");
        List<X509Certificate> certs = new ArrayList<X509Certificate>();
        try {
            CertificateFactory cf = CertificateFactory.getInstance("X.509");
            for (String pem : e.certificatePems) {
                byte[] der = pemDer(pem);
                if (der == null || der.length == 0) return fail(out, "CHAIN", "bad certificate pem");
                X509Certificate c = (X509Certificate) cf.generateCertificate(new ByteArrayInputStream(der));
                if (c == null) return fail(out, "CHAIN", "bad certificate");
                certs.add(c);
            }
        } catch (Exception ex) {
            return fail(out, "CHAIN", "parse certificate failed");
        }
        X509Certificate leaf = certs.get(0);
        X509Certificate root = certs.get(certs.size() - 1);
        out.serial = serialHex(leaf.getSerialNumber());
        out.subject = leaf.getSubjectX500Principal().getName();
        out.issuer = leaf.getIssuerX500Principal().getName();
        out.rootSubject = root.getSubjectX500Principal().getName();
        String leafSub = out.subject.toLowerCase(Locale.US);
        out.strongBox = leafSub.indexOf("strongbox") >= 0;

        if (leafSub.indexOf("software") >= 0) return fail(out, "SOFTWARE_LEAF", "software leaf rejected");
        if (leafSub.indexOf("tee") < 0 && leafSub.indexOf("strongbox") < 0) {
            return fail(out, "NOT_TEE", "leaf is not TEE/StrongBox");
        }

        String rootSub = out.rootSubject.toLowerCase(Locale.US);
        if (rootSub.indexOf("software") >= 0 || rootSub.indexOf("aosp") >= 0
                || rootSub.indexOf("o=android") >= 0
                || rootSub.indexOf("cn=android") >= 0) {
            return fail(out, "SOFTWARE_ROOT", "software attestation root rejected");
        }
        try {
            if (!root.getIssuerX500Principal().equals(root.getSubjectX500Principal())) {
                return fail(out, "ROOT", "root is not self-signed");
            }
            root.verify(root.getPublicKey());
        } catch (Exception ex) {
            return fail(out, "ROOT", "root signature invalid");
        }
        try {
            int bc = root.getBasicConstraints();
            if (bc < 0) return fail(out, "ROOT", "root is not CA");
        } catch (Exception ex) {
            return fail(out, "ROOT", "root basic constraints invalid");
        }

        for (int i = 0; i < certs.size() - 1; i++) {
            X509Certificate child = certs.get(i);
            X509Certificate parent = certs.get(i + 1);
            if (!child.getIssuerX500Principal().equals(parent.getSubjectX500Principal())) {
                return fail(out, "CHAIN", "issuer mismatch at " + i);
            }
            try {
                child.verify(parent.getPublicKey());
            } catch (Exception ex) {
                return fail(out, "CHAIN", "signature invalid at " + i);
            }
        }

        String spki = sha256Hex(root.getPublicKey().getEncoded());
        boolean pinned = false;
        for (String pin : pins) {
            if (pin != null && pin.equalsIgnoreCase(spki)) { pinned = true; break; }
        }
        if (!pinned) return fail(out, "ROOT", "root spki not pinned");

        String leafAlgo = leaf.getPublicKey().getAlgorithm();
        if (!"EC".equalsIgnoreCase(leafAlgo) && !"RSA".equalsIgnoreCase(leafAlgo)) {
            return fail(out, "ALGO", "unsupported leaf key " + leafAlgo);
        }
        if (out.algorithm.length() > 0) {
            String a = out.algorithm.toLowerCase(Locale.US);
            if (("ec".equals(a) || "ecdsa".equals(a)) && !"EC".equalsIgnoreCase(leafAlgo)) {
                return fail(out, "ALGO", "algorithm attribute mismatch");
            }
            if ("rsa".equals(a) && !"RSA".equalsIgnoreCase(leafAlgo)) {
                return fail(out, "ALGO", "algorithm attribute mismatch");
            }
        }

        long minAfter = Long.MAX_VALUE;
        for (X509Certificate c : certs) {
            long nb = c.getNotBefore().getTime();
            long na = c.getNotAfter().getTime();
            if (nowMs < nb) {
                out.minNotAfter = nb;
                out.expiresUtc = utc(na);
                return fail(out, "NOT_YET_VALID", "certificate not valid yet " + utc(nb));
            }
            if (nowMs >= na) {
                out.minNotAfter = na;
                out.expiresUtc = utc(na);
                return fail(out, "EXPIRED", "expired " + utc(na));
            }
            if (na < minAfter) minAfter = na;
        }
        out.minNotAfter = minAfter;
        out.expiresUtc = utc(minAfter);
        out.daysLeft = Math.max(0L, (minAfter - nowMs) / DAY_MS);
        if (minValidityDays > 0 && minAfter - nowMs < minValidityDays * DAY_MS) {
            out.valid = false;
            out.reason = "SOON";
            out.detail = "expires " + out.expiresUtc + " (< " + minValidityDays + "d)";
            return out;
        }

        if (revoked != null) {
            for (X509Certificate c : certs) {
                String hit = revokedReason(revoked, c.getSerialNumber());
                if (hit != null) {
                    out.valid = false;
                    out.reason = "REVOKED";
                    out.detail = hit;
                    return out;
                }
            }
        }

        try {
            PrivateKey priv = parsePrivateKey(e.privateKeyPem);
            if (priv == null) return fail(out, "PRIVATE_KEY", "unparseable private key");
            String sigAlg;
            PublicKey pub = leaf.getPublicKey();
            if ("EC".equalsIgnoreCase(pub.getAlgorithm())) {
                if (!"EC".equalsIgnoreCase(priv.getAlgorithm())) return fail(out, "KEY_MISMATCH", "key type mismatch");
                sigAlg = "SHA256withECDSA";
            } else if ("RSA".equalsIgnoreCase(pub.getAlgorithm())) {
                if (!"RSA".equalsIgnoreCase(priv.getAlgorithm())) return fail(out, "KEY_MISMATCH", "key type mismatch");
                sigAlg = "SHA256withRSA";
            } else {
                return fail(out, "ALGO", "unsupported key type");
            }
            Signature signer = Signature.getInstance(sigAlg);
            signer.initSign(priv);
            signer.update(PROBE);
            byte[] sig = signer.sign();
            Signature verifier = Signature.getInstance(sigAlg);
            verifier.initVerify(pub);
            verifier.update(PROBE);
            if (!verifier.verify(sig)) return fail(out, "KEY_MISMATCH", "private key does not match leaf");
        } catch (Exception ex) {
            return fail(out, "KEY_MISMATCH", "private key check failed");
        }

        out.valid = true;
        out.reason = "VALID";
        out.detail = "ok";
        return out;
    }

    static String revokedReason(Map<String, String> revoked, BigInteger serial) {
        if (revoked == null || serial == null) return null;
        String hex = serialHex(serial);
        String hit = revoked.get(hex);
        if (hit != null) return hit;
        String dec = serial.toString(10);
        hit = revoked.get(dec);
        if (hit != null) return hit;
        hit = revoked.get(serial.toString(16).toLowerCase(Locale.US));
        return hit;
    }

    static String normalizeSerialHex(String s) {
        if (s == null) return "";
        String v = s.trim().toLowerCase(Locale.US);
        if (v.startsWith("0x")) v = v.substring(2);
        int i = 0;
        while (i < v.length() - 1 && v.charAt(i) == '0') i++;
        return v.substring(i);
    }

    static String serialHex(BigInteger serial) {
        return normalizeSerialHex(serial.toString(16));
    }

    private static PrivateKey parsePrivateKey(String pemText) {
        Matcher m = PEM.matcher(pemText);
        String label = null;
        String body = null;
        while (m.find()) {
            label = m.group(1).toUpperCase(Locale.US);
            body = m.group(2);
            break;
        }
        if (label == null) return null;
        byte[] der = decodeBase64(body);
        if (der == null || der.length == 0) return null;
        try {
            if ("PRIVATE KEY".equals(label)) {
                PKCS8EncodedKeySpec spec = new PKCS8EncodedKeySpec(der);
                String[] algs = {"EC", "RSA"};
                for (String alg : algs) {
                    try {
                        return KeyFactory.getInstance(alg).generatePrivate(spec);
                    } catch (Exception ignored) {}
                }
                return null;
            }
            if ("EC PRIVATE KEY".equals(label)) {
                byte[] pkcs8 = wrapEcSec1(der);
                return KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(pkcs8));
            }
            if ("RSA PRIVATE KEY".equals(label)) {
                byte[] pkcs8 = wrapRsaPkcs1(der);
                return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(pkcs8));
            }
        } catch (Exception ignored) {}
        return null;
    }

    private static byte[] wrapEcSec1(byte[] sec1) throws Exception {
        Tlv outer = readTlv(sec1, 0);
        if (outer.tag != 0x30 || outer.end != sec1.length) throw new Exception("bad sec1");
        byte[] curveOid = OID_P256;
        int p = outer.valueStart;
        while (p < outer.end) {
            Tlv t = readTlv(sec1, p);
            if (t.tag == 0xA0) {
                Tlv oid = readTlv(sec1, t.valueStart);
                if (oid.tag == 0x06) curveOid = Arrays.copyOfRange(sec1, oid.start, oid.end);
            }
            p = t.end;
        }
        byte[] algSeq = seq(concat(OID_EC_PUBLIC_KEY, curveOid));
        byte[] octets = tlv(0x04, sec1);
        return seq(concat(new byte[]{0x02, 0x01, 0x00}, concat(algSeq, octets)));
    }

    private static byte[] wrapRsaPkcs1(byte[] pkcs1) {
        byte[] algSeq = seq(concat(OID_RSA_ENCRYPTION, new byte[]{0x05, 0x00}));
        byte[] octets = tlv(0x04, pkcs1);
        return seq(concat(new byte[]{0x02, 0x01, 0x00}, concat(algSeq, octets)));
    }

    private static final class Tlv {
        int tag, start, valueStart, end;
    }

    private static Tlv readTlv(byte[] b, int off) throws Exception {
        if (off + 2 > b.length) throw new Exception("short tlv");
        Tlv t = new Tlv();
        t.start = off;
        t.tag = b[off] & 0xff;
        int len = b[off + 1] & 0xff;
        int pos = off + 2;
        if ((len & 0x80) != 0) {
            int n = len & 0x7f;
            if (n <= 0 || n > 4 || pos + n > b.length) throw new Exception("bad len");
            len = 0;
            for (int i = 0; i < n; i++) len = (len << 8) | (b[pos++] & 0xff);
        }
        t.valueStart = pos;
        t.end = pos + len;
        if (t.end > b.length || t.end < t.valueStart) throw new Exception("truncated tlv");
        return t;
    }

    private static byte[] seq(byte[] content) { return tlv(0x30, content); }

    private static byte[] tlv(int tag, byte[] content) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(content.length + 6);
        out.write(tag);
        int n = content.length;
        if (n < 128) {
            out.write(n);
        } else if (n < 256) {
            out.write(0x81);
            out.write(n);
        } else if (n < 65536) {
            out.write(0x82);
            out.write((n >> 8) & 0xff);
            out.write(n & 0xff);
        } else {
            out.write(0x83);
            out.write((n >> 16) & 0xff);
            out.write((n >> 8) & 0xff);
            out.write(n & 0xff);
        }
        out.write(content, 0, content.length);
        return out.toByteArray();
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] r = new byte[a.length + b.length];
        System.arraycopy(a, 0, r, 0, a.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    private static String stripWrapper(String s) {
        String t = s == null ? "" : s.trim();
        if (t.startsWith("<![CDATA[") && t.endsWith("]]>")) {
            t = t.substring(9, t.length() - 3).trim();
        }
        return t;
    }

    private static byte[] pemDer(String pem) {
        String text = pem.trim();
        Matcher m = PEM.matcher(text);
        if (m.find()) {
            if (!"CERTIFICATE".equalsIgnoreCase(m.group(1).trim())) return null;
            return decodeBase64(m.group(2));
        }
        return decodeBase64(text);
    }

    private static byte[] decodeBase64(String s) {
        try {
            String clean = s.replaceAll("\\s+", "");
            if (clean.length() == 0) return null;
            return java.util.Base64.getDecoder().decode(clean);
        } catch (Exception e) {
            return null;
        }
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    static String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(data);
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) sb.append(String.format(Locale.US, "%02x", b & 0xff));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    static String utc(long ms) {
        if (ms <= 0) return "";
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm 'UTC'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date(ms));
    }

    private static Result fail(Result r, String reason, String detail) {
        r.valid = false;
        r.reason = reason;
        r.detail = detail == null ? "" : detail;
        return r;
    }

    static Set<String> emptyRevocation() {
        return new HashSet<String>();
    }
}
