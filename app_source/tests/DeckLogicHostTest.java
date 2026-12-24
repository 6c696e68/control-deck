import static com.local.ctrldeck.OneClickStatus.Kind.*;

import com.local.ctrldeck.DeckState;
import com.local.ctrldeck.KbText;
import com.local.ctrldeck.OneClickStatus;
import com.local.ctrldeck.Readiness;
import com.local.ctrldeck.Readiness.KbLevel;
import com.local.ctrldeck.TextMatch;
import java.time.Instant;
import java.util.List;
import java.util.TimeZone;

/** Host-side tests for the pure-Java deck logic (Task 3). No Android classes. */
public final class DeckLogicHostTest {
    private static int passed = 0;

    public static void main(String[] args) throws Exception {
        testDeckState();
        testReadiness();
        testOneClickStatus();
        testTextMatch();
        testKbText();
        System.out.println("PASS: " + passed + " deck logic host checks");
    }

    private static DeckState ready() {
        return DeckState.parse("v=1\nts=5\nmanager=hidden\nusb=off\nprops=clean\nbank=on");
    }

    private static DeckState stateWith(String manager, String usb, String props, String bank) {
        return DeckState.parse("v=1\nts=5\nmanager=" + manager + "\nusb=" + usb
                + "\nprops=" + props + "\nbank=" + bank);
    }

    private static void testDeckState() {
        eq(null, DeckState.parse(""), "empty state -> null");
        eq(null, DeckState.parse(null), "null state -> null");
        eq(null, DeckState.parse("v=1\nts=5\nmanager=hidden\nusb=off\nprops=clean"), "missing bank -> null");
        eq(null, DeckState.parse("v=2\nts=5\nmanager=hidden\nusb=off\nprops=clean\nbank=on"), "wrong version -> null");
        eq(null, DeckState.parse("ts=5\nmanager=hidden\nusb=off\nprops=clean\nbank=on"), "missing version -> null");
        eq(null, DeckState.parse("v=1\nts=5\nmanager=hidden\nusb=off\nprops=clean\nbank=on\nbank=off"),
                "duplicate key -> null");
        eq(null, DeckState.parse("v=1\nts=5\nmanager=maybe\nusb=off\nprops=clean\nbank=on"), "bad manager -> null");
        eq(null, DeckState.parse("v=1\nts=5\nmanager=hidden\nusb=1\nprops=clean\nbank=on"), "bad usb -> null");
        eq(null, DeckState.parse("v=1\nts=5\nmanager=hidden\nusb=off\nprops=rawx\nbank=on"), "bad props -> null");
        eq(null, DeckState.parse("v=1\nts=5\nmanager=hidden\nusb=off\nprops=clean\nbank=maybe"), "bad bank -> null");
        eq(null, DeckState.parse("v=1\nts=abc\nmanager=hidden\nusb=off\nprops=clean\nbank=on"), "bad ts -> null");
        eq(null, DeckState.parse("v=1\nts=-1\nmanager=hidden\nusb=off\nprops=clean\nbank=on"), "negative ts -> null");
        eq(null, DeckState.parse("v=1\nts=5\nmanager=hidden\nusb=off\nprops=clean\nbank=on\ngarbage"), "malformed line -> null");
        eq(null, DeckState.parse("v=1\nts=5\nnot a pair\nmanager=hidden\nusb=off\nprops=clean\nbank=on"),
                "line without = -> null");

        DeckState crlf = DeckState.parse(
                "v=1\r\nts=5\r\nmanager=hidden\r\nusb=off\r\nprops=clean\r\nbank=on\r\n");
        check("CRLF state parsed", crlf != null, "crlf");
        if (crlf != null) {
            eq(5L, crlf.ts, "ts parsed");
            eq(true, crlf.managerHidden, "managerHidden");
            eq(false, crlf.usbOn, "usbOn");
            eq(true, crlf.propsClean, "propsClean");
            eq(true, crlf.bankOn, "bankOn");
        }

        DeckState extra = DeckState.parse(
                "v=1\nts=7\nmanager=hidden\nusb=off\nprops=clean\nbank=on\nfuture=value\nother=1\n");
        check("unknown extra keys ignored", extra != null && extra.ts == 7L, "extra");

        DeckState flipped = stateWith("visible", "on", "raw", "off");
        check("flipped flags parsed", flipped != null
                && !flipped.managerHidden && flipped.usbOn && !flipped.propsClean && !flipped.bankOn,
                "flipped");
    }

    private static void testReadiness() {
        DeckState ready = ready();
        check("ready fixture parsed", ready != null, "ready");
        if (ready == null) return;
        DeckState allBad = stateWith("visible", "on", "raw", "off");
        check("allBad fixture parsed", allBad != null, "allBad");

        eq(Readiness.Level.CHECKING, Readiness.of(null, false, KbLevel.OK).level, "null state -> CHECKING");
        eq(Readiness.Level.SERVICE_DOWN, Readiness.of(null, true, KbLevel.OK).level, "serviceDown beats null state");
        eq(List.of(), Readiness.of(null, true, KbLevel.OK).missing, "empty state serviceDown has no missing list");
        eq(List.of(), Readiness.of(null, false, KbLevel.OK).missing, "CHECKING has no missing list");

        eq(Readiness.Level.SERVICE_DOWN, Readiness.of(ready, true, KbLevel.OK).level, "service down");
        eq(Readiness.Level.SERVICE_DOWN, Readiness.of(ready, true, KbLevel.EXPIRED).level, "service down beats keybox");

        Readiness bad = Readiness.of(allBad, false, KbLevel.OK);
        eq(Readiness.Level.NOT_READY, bad.level, "all bad -> NOT_READY");
        eq(List.of(Readiness.Missing.USB, Readiness.Missing.MANAGER, Readiness.Missing.PROPS),
                bad.missing, "missing order USB, MANAGER, PROPS");

        DeckState usbOnly = stateWith("hidden", "on", "clean", "on");
        Readiness u = Readiness.of(usbOnly, false, KbLevel.OK);
        eq(Readiness.Level.NOT_READY, u.level, "usb on -> NOT_READY");
        eq(List.of(Readiness.Missing.USB), u.missing, "usb missing only");

        DeckState mgrOnly = stateWith("visible", "off", "clean", "on");
        Readiness m = Readiness.of(mgrOnly, false, KbLevel.OK);
        eq(Readiness.Level.NOT_READY, m.level, "manager visible -> NOT_READY");
        eq(List.of(Readiness.Missing.MANAGER), m.missing, "manager missing only");

        DeckState propsOnly = stateWith("hidden", "off", "raw", "on");
        Readiness p = Readiness.of(propsOnly, false, KbLevel.OK);
        eq(Readiness.Level.NOT_READY, p.level, "props raw -> NOT_READY");
        eq(List.of(Readiness.Missing.PROPS), p.missing, "props missing only");

        eq(Readiness.Level.READY_WARN, Readiness.of(ready, false, KbLevel.SOON).level, "keybox soon -> READY_WARN");
        eq(Readiness.Level.READY_WARN, Readiness.of(ready, false, KbLevel.EXPIRED).level, "keybox expired -> READY_WARN");
        eq(Readiness.Level.READY, Readiness.of(ready, false, KbLevel.OK).level, "ready ok");
        eq(Readiness.Level.READY, Readiness.of(ready, false, KbLevel.UNKNOWN).level, "unknown keybox does not block READY");
        eq(Readiness.Level.READY, Readiness.of(ready, false, null).level, "null keybox treated as unknown");
        eq(List.of(), Readiness.of(ready, false, KbLevel.OK).missing, "ready has no missing list");
        eq(List.of(), Readiness.of(ready, false, KbLevel.SOON).missing, "READY_WARN has no missing list");
    }

    private static void testOneClickStatus() {
        eq(IDLE, OneClickStatus.parse(null).kind, "null status -> IDLE");
        eq(0, OneClickStatus.parse(null).step, "null status step 0");
        eq(IDLE, OneClickStatus.parse("").kind, "empty status -> IDLE");
        eq(IDLE, OneClickStatus.parse("rác").kind, "garbage status -> IDLE");
        eq(0, OneClickStatus.parse("rác").step, "garbage status step 0");
        eq(IDLE, OneClickStatus.parse("bogus|msg").kind, "unknown kind -> IDLE");
        eq(IDLE, OneClickStatus.parse("idle").kind, "idle kind -> IDLE");

        OneClickStatus run = OneClickStatus.parse("run|3/7 spoof ROM props");
        eq(RUNNING, run.kind, "run -> RUNNING");
        eq(3, run.step, "run step 3");
        check("run message kept", run.message != null && run.message.contains("spoof ROM props"), "run message");

        OneClickStatus err = OneClickStatus.parse("err|empty package");
        eq(ERROR, err.kind, "err -> ERROR");
        eq(0, err.step, "err step 0");
        eq("empty package", err.message, "err message");

        OneClickStatus queued = OneClickStatus.parse("queued|4 app");
        eq(QUEUED, queued.kind, "queued -> QUEUED");
        eq(0, queued.step, "queued step 0");
        eq("4 app", queued.message, "queued message");

        OneClickStatus ok = OneClickStatus.parse("ok|4 app");
        eq(OK, ok.kind, "ok -> OK");
        eq(0, ok.step, "ok step 0");
        eq("4 app", ok.message, "ok message");

        eq(1, OneClickStatus.parse("run|1/7 USB off").step, "step 1");
        eq(7, OneClickStatus.parse("run|7/7 save selection").step, "step 7");
        eq(0, OneClickStatus.parse("run|0/7 zero").step, "step 0 out of range");
        eq(0, OneClickStatus.parse("run|8/7 eight").step, "step 8 out of range");
        eq(0, OneClickStatus.parse("run|-1/7 negative").step, "negative step out of range");
        eq(0, OneClickStatus.parse("run|3/8 wrong total").step, "wrong step total");
        eq(0, OneClickStatus.parse("run|abc").step, "non numeric step");
        eq(0, OneClickStatus.parse("run").step, "missing message step 0");

        OneClickStatus crlf = OneClickStatus.parse("run|2/7 hide root apps\r\n");
        eq(RUNNING, crlf.kind, "CRLF status kind");
        eq(2, crlf.step, "CRLF status step");
        eq("2/7 hide root apps", crlf.message, "CRLF message trimmed");
    }

    private static void testTextMatch() {
        eq(true, TextMatch.matches("ngan hang", "Ngân hàng Số", "vn.x"), "search without diacritics");
        eq(true, TextMatch.matches("dien", "Điện lực", "vn.y"), "search d for đ");
        eq(false, TextMatch.matches("mb", "TPBank", "com.tpb"), "no substring match");
        eq(true, TextMatch.matches(null, "Ngân hàng", "vn.x"), "null query matches all");
        eq(true, TextMatch.matches("", "Ngân hàng", "vn.x"), "empty query matches all");
        eq(true, TextMatch.matches("   ", null, null), "blank query matches all");
        eq(true, TextMatch.matches(null, null, null), "null query and fields");
        eq(true, TextMatch.matches("NGÂN HÀNG", "ngân hàng số", null), "query with diacritics");
        eq(true, TextMatch.matches("dong", "Đông Á", null), "label đ without diacritics");
        eq(true, TextMatch.matches("dong a", "Đông Á", null), "label đ and Á");
        eq(true, TextMatch.matches("ngan", "Ngân", null), "label diacritics");
        eq(true, TextMatch.matches("tpbank", "TPBank", "com.tpb"), "case insensitive label");
        eq(true, TextMatch.matches("tpb", "TPBank", "com.tpb"), "match package");
        eq(true, TextMatch.matches("com", "TPBank", "com.tpb"), "match package substring");
        eq(false, TextMatch.matches("xyz", "Ngân hàng", null), "no match");
        eq(true, TextMatch.matches("ngan", null, "vn.ngan"), "null label safe");
        eq(false, TextMatch.matches("xyz", null, null), "null label and package safe");
        eq(true, TextMatch.matches("điện", "Dien", null), "query đ maps to d");
        eq(true, TextMatch.matches("ĐIỆN", "dien", null), "uppercase Đ maps to d");
    }

    private static void testKbText() {
        eq("Còn 23 ngày", KbText.left(23, 560), "days left");
        eq("Còn 5 giờ", KbText.left(0, 5), "hours left");
        eq("Đã hết hạn", KbText.left(0, -1), "expired negative hours");
        eq("Còn dưới 1 giờ", KbText.left(0, 0), "under one hour remaining");
        eq("Đã hết hạn", KbText.left(0, -5), "negative hours");
        eq("Đã hết hạn", KbText.left(-1, 0), "negative days");
        eq("Đã hết hạn", KbText.left(-5, 20), "negative days beats hours");
        eq("Còn 1 ngày", KbText.left(1, 0), "one day left");
        eq("Còn 1 ngày", KbText.left(1, 5), "days beat hours");

        long midnightUtc = Instant.parse("2027-01-16T00:30:00Z").toEpochMilli();
        eq("16/01/2027 00:30", KbText.date(midnightUtc, TimeZone.getTimeZone("UTC")), "date UTC");
        eq("16/01/2027 07:30", KbText.date(midnightUtc, TimeZone.getTimeZone("Asia/Ho_Chi_Minh")), "date UTC+7");

        long boundaryUtc = Instant.parse("2027-01-15T17:30:00Z").toEpochMilli();
        eq("15/01/2027 17:30", KbText.date(boundaryUtc, TimeZone.getTimeZone("UTC")), "boundary UTC day");
        eq("16/01/2027 00:30", KbText.date(boundaryUtc, TimeZone.getTimeZone("Asia/Ho_Chi_Minh")),
                "boundary UTC+7 next day");

        long newYorkLate = Instant.parse("2027-01-16T04:30:00Z").toEpochMilli();
        eq("15/01/2027 23:30", KbText.date(newYorkLate, TimeZone.getTimeZone("America/New_York")),
                "boundary New York previous day");
        long newYorkNext = Instant.parse("2027-01-16T05:30:00Z").toEpochMilli();
        eq("16/01/2027 00:30", KbText.date(newYorkNext, TimeZone.getTimeZone("America/New_York")),
                "boundary New York next day");

        check("null timezone falls back safely", KbText.date(boundaryUtc, null) != null, "null tz");
        check("null timezone formats dd/MM/yyyy HH:mm",
                KbText.date(boundaryUtc, null).matches("\\d{2}/\\d{2}/\\d{4} \\d{2}:\\d{2}"), "null tz format");
    }

    private static void eq(Object expected, Object actual, String name) {
        boolean ok = expected == null ? actual == null : expected.equals(actual);
        check(name, ok, "expected=" + expected + " actual=" + actual);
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
