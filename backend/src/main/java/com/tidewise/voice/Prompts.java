package com.tidewise.voice;

import com.tidewise.common.Money;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.math.BigDecimal;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * English prompt texts by key, with {placeholders} the backend fills in.
 *
 * The voice lane owns the wording in {@code voice/prompts_en.properties}. Any key found there wins; the
 * defaults below only keep the call working until that file has every key. Dagbani and Twi are never
 * generated here: they are native-speaker recordings the phone plays by key, falling back to this English text.
 *
 * The file is checked when it is read ({@link #problems}): an unknown key, or a {placeholder} the backend doesn't
 * fill, would break a call, so that line is skipped with a warning. Prompts over the length rule are only warned
 * about here; {@code PromptsFileTest} fails on them.
 */
@Component
public class Prompts {

    private static final Logger log = LoggerFactory.getLogger(Prompts.class);
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([a-zA-Z]+)}");
    static final String FILE = "voice/prompts_en.properties";
    /** AGENTS.md: "no prompt longer than about two short sentences". */
    static final int MAX_SENTENCES = 2;
    static final int MAX_CHARS = 110;

    /** Backend fallback wording. Each prompt is at most two short sentences (AGENTS.md). */
    static final Map<String, String> DEFAULTS = Map.ofEntries(
            Map.entry("main.welcome", "Welcome to TideWise, {name}."),
            Map.entry("main.keys", "Press star to repeat a message, 5 to practise the keypad, or 0 on a menu for help."),
            Map.entry("main.menu", "Press 1 for your balance, 2 to send money, 9 for your last transactions, or 3 for language."),
            Map.entry("main.not_registered", "This number has no TideWise wallet yet. Goodbye."),
            Map.entry("main.goodbye", "Thank you for using TideWise. Goodbye."),
            Map.entry("balance.say", "Your balance is {balance}. Press hash for the main menu, or 9 for your last transactions."),
            Map.entry("send.enter_number", "Enter the 10-digit number to send to, then press hash."),
            Map.entry("send.unknown_number", "That number has no TideWise wallet. Enter the number again, then press hash."),
            Map.entry("send.self", "You cannot send money to your own number. Enter another number, then press hash."),
            Map.entry("send.enter_amount", "Enter the amount in cedis, then press hash."),
            Map.entry("send.readback", "You are sending {amount} to {name}. Press 1 to confirm, or 2 to cancel."),
            Map.entry("send.held", "{amount} will go to {name} in {wait}. Press 2 now to cancel, or hash to finish."),
            Map.entry("send.held_cancelled", "Cancelled, {amount} is back in your wallet. Your balance is {balance}."),
            Map.entry("send.too_late", "That money has already been sent, so it cannot be cancelled."),
            // Before her PIN, the menu says only THAT there is news; who and how much come after the PIN.
            Map.entry("main.news", "There is news about your money. Press 1 and your PIN to hear it."),
            Map.entry("main.cancel_held", "Press 4 to cancel the payment that is waiting."),
            Map.entry("balance.held", "{amount} is waiting to be sent to {name}."),
            Map.entry("history.item.SEND_HELD", "{amount} to {name}, waiting to be sent."),
            Map.entry("history.item.SEND_CANCELLED", "{amount} to {name}, cancelled."),
            Map.entry("history.item.SEND_REFUND", "{amount} came back to your wallet."),
            Map.entry("help.held", "Press 2 to cancel this payment and keep your money, or hash to let it go."),
            Map.entry("send.cancelled", "Cancelled. No money was sent."),
            Map.entry("send.done", "Sent {amount} to {name}. Your balance is {balance}."),
            Map.entry("send.insufficient", "You do not have enough money for this. Your balance is {balance}."),
            Map.entry("pin.enter", "Enter your 4-digit PIN on your keypad."),
            Map.entry("pin.enter_view", "To hear your account, enter your 4-digit PIN on your keypad."),
            Map.entry("pin.wrong", "That PIN is not right, you have {tries} left. Enter your PIN again."),
            Map.entry("pin.locked", "Too many wrong PINs, so payments are locked for {minutes} minutes. Goodbye."),
            Map.entry("limit.daily", "This is over your daily limit. You can still use {remaining} today."),
            Map.entry("cashout.readback", "{name} at {place} wants to give you {amount} cash."),
            Map.entry("cashout.notes", "You will get {notes}."),
            Map.entry("cashout.confirm", "Press 1 to approve, or 2 to refuse."),
            Map.entry("cashout.count", "Count them: {notes}."),
            Map.entry("cashout.done", "Approved, {amount} withdrawn. Your balance is {balance}."),
            Map.entry("cashout.refused", "Refused, no money was taken. Goodbye."),
            Map.entry("cashout.expired", "This cash out request has ended. Ask the agent to send it again."),
            Map.entry("cashout.insufficient", "You do not have enough money for this cash out. Your balance is {balance}."),
            Map.entry("history.say", "Your last transactions. {items} Press star to hear them again, or hash for the main menu."),
            Map.entry("history.none", "You have no transactions yet. Press hash for the main menu."),
            Map.entry("history.item.SEND_OUT", "{amount} sent to {name}."),
            Map.entry("history.item.SEND_IN", "{amount} received from {name}."),
            Map.entry("history.item.CASHOUT", "{amount} cash out with {name}."),
            Map.entry("history.item.DEPOSIT", "{amount} added to your wallet."),
            Map.entry("lang.menu", "Press 1 for English, or 2 for Dagbani."),
            // Recorded by a native speaker in BOTH languages, since she hasn't chosen yet.
            Map.entry("lang.first", "Welcome to TideWise. Press 1 for English, or 2 for Dagbani."),
            Map.entry("lang.set", "Language changed."),
            Map.entry("common.invalid", "Sorry, that key is not on the menu."),
            Map.entry("common.timeout_goodbye", "We did not hear anything. Goodbye."),
            Map.entry("common.error", "Sorry, something went wrong. Please try again later."),
            // Money received: the alert call, and the start of her next call if she missed it.
            Map.entry("receive.intro", "This is TideWise."),
            Map.entry("receive.say", "{name} sent you {amount}."),
            Map.entry("receive.more", "You also have {more}. Press 9 on the main menu to hear them."),
            Map.entry("receive.menu", "Press 1 for the main menu, or hash to end the call."),
            Map.entry("receive.missed", "While you were away, {name} sent you {amount}."),
            Map.entry("help.receive", "Press star to hear this again, 1 for the main menu, or hash to end the call."),
            // Trusted contact (family member or helper): a safety alert on a large send or cash-out. Never her balance or PIN.
            Map.entry("helper.intro", "This is TideWise, with a safety alert."),
            Map.entry("helper.send", "{owner} is sending {amount} to {name}."),
            Map.entry("helper.cashout", "{owner} took out {amount} cash with {name}."),
            Map.entry("helper.menu", "If this was not expected, please call {first}. Press star to hear this again, or hash to end the call."),
            Map.entry("help.helper", "This is only an alert, you never need her PIN. Press star to hear it again, or hash to end the call."),
            // Keypad practice, first call only, after the language. Recorded by native speakers like every prompt.
            Map.entry("practice.offer", "To practise the keypad first, press any key. To skip, just wait."),
            Map.entry("practice.intro", "Practice only, no money moves. Never type your PIN here."),
            Map.entry("practice.5", "Find the middle key, in the second row. That is 5, press it."),
            Map.entry("practice.2", "Move up one row to 2. Press it."),
            Map.entry("practice.1", "Left of 2 is 1. Press it."),
            Map.entry("practice.0", "Bottom middle is 0, for help. Press it."),
            Map.entry("practice.star", "Left of 0 is star, to repeat. Press it."),
            Map.entry("practice.hash", "Right of 0 is hash, to go back or finish. Press it."),
            Map.entry("practice.wrong", "That is {key}. Try again."),
            Map.entry("practice.good", "Good."),
            Map.entry("practice.later", "That is fine. We will carry on."),
            Map.entry("practice.done", "Practice complete. Star repeats, 0 is help, and hash goes back."),
            // Help: 0 on a menu, the second silence, or the third wrong key in a row.
            Map.entry("help.main", "Star repeats, 5 practises the keypad, hash goes back. Names and amounts are read to you before you confirm."),
            Map.entry("help.info", "Press hash to go back to the main menu. Press star to hear this again."),
            Map.entry("help.send_number", "Type the 10-digit phone number, then press hash. Press hash alone to go back."),
            Map.entry("help.amount", "Type the amount in whole cedis, then press hash. Press hash alone to go back."),
            Map.entry("help.readback", "Press 1 if the name and amount are right, or 2 to cancel. Press star to hear them again."),
            Map.entry("help.pin", "Type your 4-digit PIN on your own keypad, nobody else ever needs it. Press hash alone to cancel."),
            Map.entry("help.language", "Press 1 for English, or 2 for Dagbani. You can change it later from the main menu."),
            Map.entry("help.cashout", "Press 1 to approve this cash out with your PIN, or 2 to refuse it. The agent never needs your PIN.")
    );

    private final Map<String, String> texts;

    /** A money value in a prompt: spoken as "12 cedis 50 pesewas", and carried as "12.50" for number recordings. */
    public record Amount(BigDecimal value) {}

    public static Amount amount(BigDecimal value) {
        return new Amount(value);
    }

    /** A cash-out note breakdown: spoken as text, and carried as a list for recordings. */
    public record Notes(List<com.tidewise.wallet.CashNotes.NoteCount> notes, String spoken) {}

    /**
     * @param file classpath file with the voice lane's wording (setting {@code tidewise.voice.prompts-file});
     *             empty means built-in English only. The test profile sets it empty, so backend tests check the
     *             backend's own wording and never depend on the voice lane's.
     */
    @Autowired
    public Prompts(@Value("${tidewise.voice.prompts-file:" + FILE + "}") String file) {
        this(usable(loadFile(file)));
    }

    /** For tests: overrides as if read from the prompts file. */
    Prompts(Map<String, String> overrides) {
        Map<String, String> m = new HashMap<>(DEFAULTS);
        m.putAll(overrides);
        this.texts = Map.copyOf(m);
    }

    public Set<String> keys() {
        return texts.keySet();
    }

    /** The raw template, e.g. "Your balance is {balance}. ..." */
    public String template(String key) {
        String t = texts.get(key);
        if (t == null) throw new IllegalArgumentException("No prompt for key " + key);
        return t;
    }

    /** Fills the placeholders and, when there are any, adds the recording parts. Values are text or {@link Amount}. */
    public Step.Say say(String key, Map<String, ?> values) {
        String template = template(key);
        Matcher m = PLACEHOLDER.matcher(template);
        StringBuilder text = new StringBuilder();
        List<Step.Part> parts = new ArrayList<>();
        int last = 0;
        int piece = 1;
        while (m.find()) {
            String before = template.substring(last, m.start());
            if (recordable(before)) parts.add(new Step.Part(key + "." + piece++, before.trim()));
            Object raw = values.get(m.group(1));
            if (raw == null) throw new IllegalArgumentException("Missing value {" + m.group(1) + "} for prompt " + key);
            String v;
            if (raw instanceof Amount a) {
                v = Money.spoken(a.value());
                parts.add(new Step.Part(null, v, Money.of(a.value()).toPlainString()));
            } else if (raw instanceof Notes n) {
                v = n.spoken();
                parts.add(new Step.Part(null, v, null, n.notes()));
            } else {
                v = raw.toString();
                parts.add(new Step.Part(null, v));
            }
            text.append(before).append(v);
            last = m.end();
        }
        String rest = template.substring(last);
        text.append(rest);
        if (parts.isEmpty()) return new Step.Say(key, text.toString(), null);
        if (recordable(rest)) parts.add(new Step.Part(key + "." + piece, rest.trim()));
        return new Step.Say(key, text.toString(), List.copyOf(parts));
    }

    /**
     * A piece someone can record: it has a word or a number. The "." after a value, or the ", " between two values,
     * can't be recorded, so it gets no piece: otherwise a fully recorded prompt would still have a "missing" piece
     * and a real phone line would fall back to English for the whole sentence. The text keeps the punctuation.
     */
    static boolean recordable(String piece) {
        return piece.codePoints().anyMatch(Character::isLetterOrDigit);
    }

    public Step.Say say(String key) {
        return say(key, Map.of());
    }

    // ── The voice lane's file ──────────────────────────────────────────

    /** Reads a prompts file from the classpath; empty if it isn't there (or {@code file} is blank). */
    static Map<String, String> loadFile(String file) {
        if (file == null || file.isBlank()) return Map.of();
        ClassPathResource r = new ClassPathResource(file);
        if (!r.exists()) {
            log.info("Voice prompts: {} not found yet, using built-in English", file);
            return Map.of();
        }
        Properties p = new Properties();
        try (var in = new InputStreamReader(r.getInputStream(), StandardCharsets.UTF_8)) {
            p.load(in);
        } catch (IOException e) {
            log.warn("Voice prompts: could not read {}, using built-in English", file);
            return Map.of();
        }
        Map<String, String> m = new HashMap<>();
        p.forEach((k, v) -> m.put(k.toString().trim(), v.toString().trim()));
        log.info("Voice prompts: {} keys from {}", m.size(), file);
        return m;
    }

    /** Keeps the lines that can't break a call; warns about every problem. */
    private static Map<String, String> usable(Map<String, String> overrides) {
        Map<String, String> ok = new HashMap<>();
        overrides.forEach((key, text) -> {
            List<String> breaking = breaking(key, text);
            if (breaking.isEmpty()) ok.put(key, text);
            breaking.forEach(p -> log.warn("Voice prompts: {} (line skipped, built-in English used)", p));
        });
        problems(ok).forEach(p -> log.warn("Voice prompts: {}", p));
        return ok;
    }

    /**
     * Everything wrong with the voice lane's wording, as plain sentences: unknown keys, {placeholders} that don't
     * match the backend's, and prompts over the length rule. Empty means the file is fine.
     */
    static List<String> problems(Map<String, String> overrides) {
        List<String> out = new ArrayList<>();
        new TreeMap<>(overrides).forEach((key, text) -> {
            out.addAll(breaking(key, text));
            if (!DEFAULTS.containsKey(key)) return;
            Set<String> missing = new TreeSet<>(placeholders(DEFAULTS.get(key)));
            missing.removeAll(placeholders(text));
            if (!missing.isEmpty()) out.add(key + ": leaves out " + braces(missing) + ", so she would not hear it");
            if (!key.equals("history.say")) {   // its {items} are filled in: the frame is what counts
                int sentences = sentences(text);
                if (sentences > MAX_SENTENCES) out.add(key + ": " + sentences + " sentences, at most " + MAX_SENTENCES);
                if (text.length() > MAX_CHARS) out.add(key + ": " + text.length() + " characters, at most " + MAX_CHARS);
            }
        });
        return out;
    }

    /** Problems that would break a call: an unknown key, or a placeholder the backend never fills. */
    private static List<String> breaking(String key, String text) {
        if (!DEFAULTS.containsKey(key)) return List.of(key + ": not a prompt key (typo?)");
        Set<String> extra = new TreeSet<>(placeholders(text));
        extra.removeAll(placeholders(DEFAULTS.get(key)));
        return extra.isEmpty() ? List.of() : List.of(key + ": the backend does not fill " + braces(extra));
    }

    static Set<String> placeholders(String text) {
        Set<String> s = new TreeSet<>();
        Matcher m = PLACEHOLDER.matcher(text);
        while (m.find()) s.add(m.group(1));
        return s;
    }

    /**
     * Sentences, as a listener hears them. A one- or two-word sentence ("Good.", "Cancelled.", "Goodbye.")
     * doesn't count against the rule: it's short by any measure.
     */
    static int sentences(String text) {
        int n = 0;
        for (String s : text.split("(?<=[.?!])\\s+")) {
            if (s.isBlank()) continue;
            if (s.trim().split("\\s+").length > 2) n++;
        }
        return n;
    }

    private static String braces(Set<String> names) {
        return String.join(", ", names.stream().map(n -> "{" + n + "}").toList());
    }
}
