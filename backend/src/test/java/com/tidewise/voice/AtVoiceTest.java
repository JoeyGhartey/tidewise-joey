package com.tidewise.voice;

import com.tidewise.agent.CashoutRepository;
import com.tidewise.common.RateLimiter;
import com.tidewise.wallet.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.tidewise.wallet.WalletDemoSeeder.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The Africa's Talking voice webhook, driven by simulated AT requests (no AT account needed). */
@SpringBootTest(properties = {"tidewise.voice.mode=africastalking", "tidewise.voice.at-number=+233302000000"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AtVoiceTest {

    static final Pattern CALLBACK = Pattern.compile("callbackUrl=\"http://localhost/api/voice/at/(c_[a-z0-9]+)/input\\?stepId=(\\d+)\"");

    @Autowired MockMvc mvc;
    @Autowired WalletDemoSeeder seeder;
    @Autowired WalletRepository wallets;
    @Autowired WalletTxRepository txs;
    @Autowired PendingTransferRepository transfers;
    @Autowired CashoutRepository cashouts;
    @Autowired AgentRepository agents;
    @Autowired PinGuard pins;
    @Autowired RateLimiter limiter;
    @Autowired WalletService walletService;
    @Autowired WalletProperties walletProps;
    @Autowired CallStore callStore;

    @BeforeEach
    void freshSampleData() {
        cashouts.deleteAll();
        transfers.deleteAll();
        txs.deleteAll();
        wallets.deleteAll();
        agents.deleteAll();
        for (String p : List.of("+233245100001", "+233245100002", "+233245100003")) {
            pins.unlock(p);
            limiter.reset("cashout-create:" + p);
            limiter.reset("flash:" + p);
        }
        callStore.clearAll();
        seeder.seed();
    }

    /** What AT would post, and the XML we answer. */
    String at(String url, String... form) throws Exception {
        MockHttpServletRequestBuilder rb = post(url).contentType(MediaType.APPLICATION_FORM_URLENCODED);
        for (int i = 0; i < form.length; i += 2) rb = rb.param(form[i], form[i + 1]);
        return mvc.perform(rb).andExpect(status().isOk()).andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_XML))
                .andReturn().getResponse().getContentAsString();
    }

    /** She presses keys on the GetDigits the last XML asked for. */
    String press(String xml, String digits) throws Exception {
        Matcher m = CALLBACK.matcher(xml);
        assertThat(m.find()).as("expected a GetDigits in " + xml).isTrue();
        return at("/api/voice/at/" + m.group(1) + "/input?stepId=" + m.group(2), "dtmfDigits", digits);
    }

    String silence(String xml) throws Exception {
        Matcher m = CALLBACK.matcher(xml);
        assertThat(m.find()).isTrue();
        return at("/api/voice/at/" + m.group(1) + "/timeout?stepId=" + m.group(2));
    }

    static String spoken(String xml) {
        StringBuilder sb = new StringBuilder();
        Matcher m = Pattern.compile("<Say playBeep=\"false\">(.*?)</Say>").matcher(xml);
        while (m.find()) sb.append(m.group(1)).append(' ');
        return sb.toString().trim();
    }

    String inbound(String session, String phone) throws Exception {
        return at("/api/voice/at", "sessionId", session, "isActive", "1", "direction", "Inbound", "callerNumber", phone);
    }

    @Test
    void sheDialsInAndHearsTheMenuAsAtXml() throws Exception {
        String xml = inbound("ATs1", "+233245100001");
        assertThat(xml).startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?><Response><GetDigits numDigits=\"1\" timeout=\"15\" finishOnKey=\"#\" callbackUrl=\"http://localhost/api/voice/at/c_");
        assertThat(spoken(xml)).startsWith("Welcome to TideWise, Zuweira. Press star to repeat a message, 5 to practise the keypad, or 0 on a menu for help. Press 1 for your balance");
        assertThat(xml).containsPattern("</GetDigits><Redirect>http://localhost/api/voice/at/c_[a-z0-9]+/timeout\\?stepId=\\d+</Redirect></Response>$");
    }

    @Test
    void theStageCashOutOnARealLine() throws Exception {
        long kofi = agents.findAllByOrderByIdAsc().get(0).getId();
        mvc.perform(post("/api/agent/cashouts").contentType(MediaType.APPLICATION_JSON)
                .content("{\"agentId\":" + kofi + ",\"customerPhone\":\"" + HERO_PHONE + "\",\"amount\":50}")).andExpect(status().isCreated());

        // We rang her (outbound); she picked up, and AT asks us what to say
        String xml = at("/api/voice/at", "sessionId", "ATs2", "isActive", "1", "direction", "Outbound",
                "callerNumber", "+233302000000", "destinationNumber", "+233245100001");
        assertThat(spoken(xml)).isEqualTo("Kofi at Aboabo Market wants to give you 50 cedis cash. You will get one 50-cedi note. "
                + "Press 1 to approve, or 2 to refuse.");

        xml = press(xml, "1");
        assertThat(xml).contains("<GetDigits numDigits=\"4\" timeout=\"20\" finishOnKey=\"#\"");
        xml = press(xml, "1234");
        assertThat(spoken(xml)).startsWith("Approved, 50 cedis withdrawn. Your balance is 230 cedis. Count them: one 50-cedi note.");
        assertThat(xml).doesNotContain("<GetDigits");                 // the call ends after this
        assertThat(xml).contains("<Play url=\"http://localhost/voice/en/main.goodbye.mp3\"/>");   // a recording, when there is one
        assertThat(xml).doesNotContain("1234");
        assertThat(walletService.balance(HERO_PHONE)).isEqualByComparingTo("230");
    }

    @Test
    void hashAloneComesAsNoDigitsAndMeansBackAfterTheStrayHash() throws Exception {
        String bal = press(press(inbound("ATs3", "+233245100001"), "1"), "1234");   // PIN sent at its 4th digit
        assertThat(spoken(bal)).startsWith("Your balance is 280 cedis.");
        String quiet = press(bal, "");                                // the "then press hash": ignored, nothing said
        assertThat(spoken(quiet)).isEmpty();
        assertThat(quiet).contains("<GetDigits numDigits=\"1\"");
        String menu = press(quiet, "");                               // a real # alone: back to the main menu
        assertThat(spoken(menu)).startsWith("Press 1 for your balance");
    }

    @Test
    void aStarWhileTypingRepeats() throws Exception {
        String number = press(inbound("ATs4", "+233245100001"), "2");
        String again = press(number, "02*");
        assertThat(spoken(again)).isEqualTo("Enter the 10-digit number to send to, then press hash.");
    }

    @Test
    void silenceUsesTheRedirectAndAnOldStepIsSentAgain() throws Exception {
        String menu = inbound("ATs5", "+233245100001");
        String repeat = silence(menu);
        assertThat(spoken(repeat)).startsWith("Press 1 for your balance");
        // AT retries the old URL: the call doesn't move, we send the latest prompt again
        assertThat(silence(menu)).isEqualTo(repeat);
    }

    @Test
    void whenAtSaysTheCallIsOverWeHangUp() throws Exception {
        String menu = inbound("ATs6", "+233245100001");
        at("/api/voice/at", "sessionId", "ATs6", "isActive", "0");
        assertThat(press(menu, "1")).isEqualTo("<?xml version=\"1.0\" encoding=\"UTF-8\"?><Response/>");
    }

    @Test
    void anUnusableCallerHearsSorryThenTheCallEnds() throws Exception {
        assertThat(inbound("ATs7", "not-a-number")).isEqualTo("<?xml version=\"1.0\" encoding=\"UTF-8\"?><Response>"
                + "<Say playBeep=\"false\">Sorry, something went wrong. Please try again later.</Say></Response>");
    }

    @Test
    void aNumberOrAmountWaitsForTheHashButThePinGoesAtItsFourthDigit() throws Exception {
        String number = press(inbound("ATs8", "+233245100001"), "2");
        assertThat(number).contains("<GetDigits numDigits=\"11\" timeout=\"20\" finishOnKey=\"#\"");   // 10 + room for the #
        String amount = press(number, "0245100003");
        assertThat(amount).contains("<GetDigits numDigits=\"6\"");
        String pin = press(press(amount, "30"), "1");
        assertThat(pin).contains("<GetDigits numDigits=\"4\"");                                    // no # asked for
    }

    @Test
    void anOutboundCallFindsHerWhicheverFieldHerNumberIsIn() throws Exception {
        long kofi = agents.findAllByOrderByIdAsc().get(0).getId();
        mvc.perform(post("/api/agent/cashouts").contentType(MediaType.APPLICATION_JSON)
                .content("{\"agentId\":" + kofi + ",\"customerPhone\":\"" + HERO_PHONE + "\",\"amount\":50}")).andExpect(status().isCreated());
        // her number in callerNumber, ours in destinationNumber (the other way round from theStageCashOutOnARealLine)
        String xml = at("/api/voice/at", "sessionId", "ATs9", "isActive", "1", "direction", "Outbound",
                "callerNumber", "+233245100001", "destinationNumber", "+233302000000");
        assertThat(spoken(xml)).startsWith("Kofi at Aboabo Market wants to give you 50 cedis cash.");
    }

    // ── the XML itself ──

    final AtVoiceXml xml = new AtVoiceXml();

    @Test
    void textIsEscaped() {
        Step s = new Step("c_x", "MAIN_MENU", "en", List.of(new Step.Say("x", "Kofi & Ama <sample> \"shop\"", null)), null, true, 3);
        assertThat(xml.render(s, "https://tw.example")).isEqualTo(
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?><Response><Say playBeep=\"false\">Kofi &amp; Ama &lt;sample&gt; &quot;shop&quot;</Say></Response>");
    }

    @Test
    void recordedPiecesPlayAroundTheSpokenValues() {
        // Exactly what the backend sends for cash-out notes: one recorded piece, then the value (no piece for the ".")
        Step.Say notes = new Prompts(Map.of()).say("cashout.notes",
                Map.of("notes", new Prompts.Notes(List.of(new CashNotes.NoteCount(50, 1)), "one 50-cedi note")));
        Step s = new Step("c_x", "CASHOUT_READBACK", "dag", List.of(notes), null, true, 1);
        assertThat(xml.render(s, "https://tw.example")).isEqualTo("<?xml version=\"1.0\" encoding=\"UTF-8\"?><Response>"
                + "<Play url=\"https://tw.example/voice/dag/cashout.notes.1.mp3\"/>"
                + "<Say playBeep=\"false\">one 50-cedi note</Say></Response>");
        // English has no recording of those pieces: the whole sentence is spoken
        Step en = new Step("c_x", "CASHOUT_READBACK", "en", List.of(notes), null, true, 1);
        assertThat(xml.render(en, "https://tw.example")).contains("<Say playBeep=\"false\">You will get one 50-cedi note.</Say>");
    }

    // ── outbound calls ──

    @Test
    void theDialerPostsAnAtMakeCallRequest() {
        List<String> sent = new ArrayList<>();
        AfricasTalkingVoiceDialer d = new AfricasTalkingVoiceDialer("tidewise", "+233302000000",
                (path, form) -> sent.add(path + " " + form.toSingleValueMap()));
        d.dialNow("+233245100001");
        assertThat(sent).containsExactly("/call {username=tidewise, from=+233302000000, to=+233245100001}");
    }

    @Test
    void onlyANewRingIsDialled() {
        List<String> dialled = new ArrayList<>();
        WalletService w = mock(WalletService.class);
        when(w.find(any())).thenReturn(Optional.of(new WalletService.WalletView(HERO_PHONE, "Zuweira", "Zuweira Abdulai",
                "Aboabo, Tamale", new BigDecimal("280"), "en", true, false)));
        VoiceFlowService flow = new VoiceFlowService(new CallStore(java.time.Clock.systemUTC()), new Prompts(Map.of()), w,
                mock(com.tidewise.agent.CashoutService.class), walletProps, new CashNotes(walletProps), new RateLimiter(), dialled::add);
        flow.flash(HERO_PHONE);
        flow.flash(HERO_PHONE);                       // still ringing: no second call
        assertThat(dialled).containsExactly("+233245100001");
        flow.ringForCashout(HERO_PHONE, 7L);          // a cash-out wins the line: a new call
        assertThat(dialled).hasSize(2);
    }
}
