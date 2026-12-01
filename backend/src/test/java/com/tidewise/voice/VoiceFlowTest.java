package com.tidewise.voice;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tidewise.domain.Language;
import com.tidewise.wallet.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static com.tidewise.wallet.WalletDemoSeeder.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The talking-phone contract (docs/VOICE.md), driven through the HTTP endpoints the browser phone uses. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class VoiceFlowTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired WalletDemoSeeder seeder;
    @Autowired WalletRepository wallets;
    @Autowired WalletTxRepository txs;
    @Autowired PendingTransferRepository transfers;
    @Autowired AgentRepository agents;
    @Autowired PinGuard pins;
    @Autowired WalletService walletService;

    /** Every response body this test saw, to check no PIN digits ever come back. */
    final List<String> bodies = new ArrayList<>();

    @BeforeEach
    void freshSampleData() {
        transfers.deleteAll();
        txs.deleteAll();
        wallets.deleteAll();
        agents.deleteAll();
        for (String p : List.of("+233245100001", "+233245100002", "+233245100003")) pins.unlock(p);
        seeder.seed();
    }

    JsonNode send(org.springframework.test.web.servlet.RequestBuilder rb, int expect) throws Exception {
        String body = mvc.perform(rb).andExpect(status().is(expect)).andReturn().getResponse().getContentAsString();
        bodies.add(body);
        return json.readTree(body);
    }

    JsonNode call(String phone) throws Exception {
        return send(post("/api/voice/calls").contentType(MediaType.APPLICATION_JSON)
                .content("{\"phone\":\"" + phone + "\"}"), 200);
    }

    JsonNode press(JsonNode step, String digits) throws Exception {
        return send(post("/api/voice/calls/" + step.get("callId").asText() + "/input").contentType(MediaType.APPLICATION_JSON)
                .content("{\"digits\":\"" + digits + "\"}"), 200);
    }

    JsonNode silence(JsonNode step) throws Exception {
        return send(post("/api/voice/calls/" + step.get("callId").asText() + "/timeout"), 200);
    }

    static String text(JsonNode step) {
        StringBuilder sb = new StringBuilder();
        step.get("say").forEach(s -> sb.append(s.get("text").asText()).append(' '));
        return sb.toString().trim();
    }

    static List<String> keys(JsonNode step) {
        List<String> k = new ArrayList<>();
        step.get("say").forEach(s -> k.add(s.get("key").asText()));
        return k;
    }

    @Test
    void dialingGivesTheMainMenuInTheContractShape() throws Exception {
        JsonNode s = call(HERO_PHONE);
        assertThat(s.get("callId").asText()).startsWith("c_");
        assertThat(s.get("state").asText()).isEqualTo("MAIN_MENU");
        assertThat(s.get("lang").asText()).isEqualTo("en");
        assertThat(keys(s)).containsExactly("main.welcome", "main.keys", "main.menu");
        assertThat(text(s)).startsWith("Welcome to TideWise, Zuweira. Press star to repeat a message, 5 to practise the keypad, or 0 on a menu for help. Press 1 for your balance");
        assertThat(s.get("input").get("maxDigits").asInt()).isEqualTo(1);
        assertThat(s.get("input").get("timeoutSec").asInt()).isEqualTo(15);
        assertThat(s.get("input").get("secret").asBoolean()).isFalse();
        assertThat(s.get("input").get("finishOnKey").isNull()).isTrue();
        assertThat(s.get("end").asBoolean()).isFalse();
        // A prompt with placeholders carries recording parts; one without doesn't
        assertThat(s.get("say").get(0).get("parts")).isNotNull();
        assertThat(s.get("say").get(1).has("parts")).isFalse();
    }

    @Test
    void balanceThenStarRepeatsAndHashGoesBack() throws Exception {
        JsonNode s = press(press(call(HERO_PHONE), "1"), "1234");
        assertThat(s.get("state").asText()).isEqualTo("BALANCE");
        assertThat(text(s)).isEqualTo("Your balance is 280 cedis. Press hash for the main menu, or 9 for your last transactions.");
        assertThat(text(press(s, "*"))).isEqualTo(text(s));
        JsonNode back = press(s, "#");
        assertThat(back.get("state").asText()).isEqualTo("MAIN_MENU");
        assertThat(keys(back)).containsExactly("main.menu");
    }

    @Test
    void sendJourneyReadsBackBeforeThePinAndMovesMoneyOnlyAfterIt() throws Exception {
        JsonNode s = press(call(HERO_PHONE), "2");
        assertThat(s.get("state").asText()).isEqualTo("SEND_NUMBER");
        assertThat(s.get("input").get("maxDigits").asInt()).isEqualTo(10);
        assertThat(s.get("input").get("finishOnKey").asText()).isEqualTo("#");

        s = press(s, HELPER_PHONE);
        assertThat(s.get("state").asText()).isEqualTo("SEND_AMOUNT");
        assertThat(s.get("input").get("timeoutSec").asInt()).isEqualTo(20);

        s = press(s, "30");
        assertThat(s.get("state").asText()).isEqualTo("SEND_READBACK");
        assertThat(text(s)).isEqualTo("You are sending 30 cedis to Rabi Abdulai. Press 1 to confirm, or 2 to cancel.");
        JsonNode parts = s.get("say").get(0).get("parts");
        assertThat(parts.get(0).get("key").asText()).isEqualTo("send.readback.1");
        assertThat(parts.get(1).get("key").isNull()).isTrue();
        assertThat(parts.get(1).get("text").asText()).isEqualTo("30 cedis");
        assertThat(walletService.balance(HERO_PHONE)).isEqualByComparingTo("280");

        s = press(s, "1");
        assertThat(s.get("state").asText()).isEqualTo("PIN");
        assertThat(s.get("input").get("secret").asBoolean()).isTrue();
        assertThat(s.get("input").get("maxDigits").asInt()).isEqualTo(4);
        assertThat(walletService.balance(HERO_PHONE)).isEqualByComparingTo("280");

        s = press(s, "1234");
        assertThat(s.get("state").asText()).isEqualTo("MAIN_MENU");
        assertThat(keys(s)).containsExactly("send.done", "main.menu");
        assertThat(text(s)).startsWith("Sent 30 cedis to Rabi Abdulai. Your balance is 250 cedis.");
        assertThat(walletService.balance(HERO_PHONE)).isEqualByComparingTo("250");
        assertThat(walletService.balance(HELPER_PHONE)).isEqualByComparingTo("90");
        assertThat(String.join("\n", bodies)).doesNotContain("1234");
    }

    @Test
    void cancellingAtTheReadBackMovesNothing() throws Exception {
        JsonNode s = press(press(press(call(HERO_PHONE), "2"), HELPER_PHONE), "30");
        s = press(s, "2");
        assertThat(keys(s)).containsExactly("send.cancelled", "main.menu");
        assertThat(walletService.balance(HERO_PHONE)).isEqualByComparingTo("280");
    }

    @Test
    void hashAloneGoesBackWhileTypingAndCancelsAtThePin() throws Exception {
        JsonNode s = press(press(call(HERO_PHONE), "2"), "");
        assertThat(s.get("state").asText()).isEqualTo("MAIN_MENU");
        s = press(press(press(s, "2"), HELPER_PHONE), "#");   // the "then press hash" after a full number
        assertThat(s.get("state").asText()).isEqualTo("SEND_AMOUNT");
        s = press(s, "#");                                       // a second # really goes back
        assertThat(s.get("state").asText()).isEqualTo("MAIN_MENU");
        s = press(press(press(press(s, "2"), HELPER_PHONE), "30"), "1");
        assertThat(s.get("input").get("finishOnKey").asText()).isEqualTo("#");
        s = press(s, "#");
        assertThat(keys(s)).containsExactly("send.cancelled", "main.menu");
        assertThat(walletService.balance(HERO_PHONE)).isEqualByComparingTo("280");
    }

    @Test
    void threeWrongPinsLockAndEndTheCallWithoutEchoingThem() throws Exception {
        JsonNode s = press(press(press(press(call(HERO_PHONE), "2"), HELPER_PHONE), "30"), "1");
        s = press(s, "8642");
        assertThat(s.get("state").asText()).isEqualTo("PIN");
        assertThat(text(s)).startsWith("That PIN is not right, you have 2 tries left.");
        s = press(s, "8642");
        assertThat(text(s)).startsWith("That PIN is not right, you have 1 try left.");
        s = press(s, "8642");
        assertThat(s.get("state").asText()).isEqualTo("PIN_LOCKED");
        assertThat(s.get("end").asBoolean()).isTrue();
        assertThat(text(s)).isEqualTo("Too many wrong PINs, so payments are locked for 15 minutes. Goodbye.");
        assertThat(walletService.balance(HERO_PHONE)).isEqualByComparingTo("280");
        assertThat(String.join("\n", bodies)).doesNotContain("8642");

        // The call is over
        send(post("/api/voice/calls/" + s.get("callId").asText() + "/input").contentType(MediaType.APPLICATION_JSON)
                .content("{\"digits\":\"1\"}"), 409);
        // A new call can still check the balance, but can't pay
        JsonNode again = press(press(press(press(call(HERO_PHONE), "2"), HELPER_PHONE), "10"), "1");
        assertThat(press(again, "1234").get("state").asText()).isEqualTo("PIN_LOCKED");
    }

    @Test
    void notEnoughMoneyAndTheDailyLimitAreSpoken() throws Exception {
        JsonNode s = press(press(press(press(call(HELPER_PHONE), "2"), HERO_PHONE), "100"), "1");
        s = press(s, "1234");
        assertThat(keys(s)).containsExactly("send.insufficient", "main.menu");
        assertThat(text(s)).startsWith("You do not have enough money for this. Your balance is 60 cedis.");

        Wallet hero = wallets.findByPhone("+233245100001").orElseThrow();
        hero.setDailyLimit(new BigDecimal("25"));
        wallets.save(hero);
        s = press(press(press(press(call(HERO_PHONE), "2"), HELPER_PHONE), "30"), "1");
        s = press(s, "1234");
        assertThat(keys(s)).containsExactly("limit.daily", "main.menu");
        assertThat(text(s)).startsWith("This is over your daily limit. You can still use 25 cedis today.");
    }

    @Test
    void unknownNumbersOwnNumberAndBadAmountsAreAskedAgain() throws Exception {
        JsonNode s = press(call(HERO_PHONE), "2");
        s = press(s, "0249999999");
        assertThat(s.get("state").asText()).isEqualTo("SEND_NUMBER");
        assertThat(keys(s)).containsExactly("send.unknown_number");
        s = press(s, HERO_PHONE);
        assertThat(keys(s)).containsExactly("send.self");
        s = press(s, HELPER_PHONE);
        s = press(s, "0");
        assertThat(s.get("state").asText()).isEqualTo("SEND_AMOUNT");
        assertThat(keys(s)).containsExactly("common.invalid", "send.enter_amount");
    }

    @Test
    void aWrongMenuKeySaysSorryAndRepeats() throws Exception {
        JsonNode s = press(call(HERO_PHONE), "7");
        assertThat(s.get("state").asText()).isEqualTo("MAIN_MENU");
        assertThat(keys(s)).containsExactly("common.invalid", "main.menu");
    }

    @Test
    void silenceRepeatsThenHelpsThenSaysGoodbye() throws Exception {
        JsonNode menu = press(press(call(HERO_PHONE), "1"), "1234");
        JsonNode first = silence(menu);
        assertThat(first.get("state").asText()).isEqualTo("BALANCE");
        assertThat(text(first)).isEqualTo(text(menu));
        JsonNode second = silence(menu);
        assertThat(second.get("end").asBoolean()).isFalse();
        assertThat(keys(second)).containsExactly("help.info", "balance.say");
        JsonNode third = silence(menu);
        assertThat(third.get("end").asBoolean()).isTrue();
        assertThat(keys(third)).containsExactly("common.timeout_goodbye");
        send(post("/api/voice/calls/" + menu.get("callId").asText() + "/timeout"), 409);
    }

    @Test
    void aKeyPressResetsTheSilenceCount() throws Exception {
        JsonNode s = call(HERO_PHONE);
        silence(s);
        s = press(s, "1");
        assertThat(silence(s).get("end").asBoolean()).isFalse();
    }

    @Test
    void aNumberWithNoWalletHearsGoodbye() throws Exception {
        JsonNode s = call("0249999999");
        assertThat(s.get("end").asBoolean()).isTrue();
        assertThat(keys(s)).containsExactly("main.not_registered");
        assertThat(s.get("input").isNull()).isTrue();
    }

    @Test
    void historyReadsTheLastTransactions() throws Exception {
        JsonNode s = press(press(call(HERO_PHONE), "9"), "1234");
        assertThat(s.get("state").asText()).isEqualTo("HISTORY");
        assertThat(text(s)).startsWith("Your last transactions. 20 cedis sent to Issahaku at Lamashegu, Tamale. 300 cedis added to your wallet.");
    }

    @Test
    void changingLanguageIsSavedAndSentAsLang() throws Exception {
        JsonNode s = press(press(call(HERO_PHONE), "3"), "2");
        assertThat(s.get("lang").asText()).isEqualTo("dag");
        assertThat(keys(s)).containsExactly("lang.set", "main.menu");
        assertThat(wallets.findByPhone("+233245100001").orElseThrow().getLanguage()).isEqualTo(Language.DAG);
        assertThat(call(HERO_PHONE).get("lang").asText()).isEqualTo("dag");
        // English and Dagbani only (FIN-B); 3 is not an option
        JsonNode menu = press(press(call(HERO_PHONE), "3"), "3");
        assertThat(menu.get("state").asText()).isEqualTo("LANGUAGE");
        assertThat(keys(menu)).containsExactly("common.invalid", "lang.menu");
    }

    @Test
    void flashRingsHerBackAndAnsweringOpensTheMenu() throws Exception {
        JsonNode idle = send(get("/api/demo/phones/" + HERO_PHONE + "/incoming"), 200);
        assertThat(idle.get("ringing").asBoolean()).isFalse();

        send(post("/api/voice/flash").contentType(MediaType.APPLICATION_JSON).content("{\"phone\":\"" + HERO_PHONE + "\"}"), 200);
        JsonNode ring = send(get("/api/demo/phones/" + HERO_PHONE + "/incoming"), 200);
        assertThat(ring.get("ringing").asBoolean()).isTrue();
        assertThat(ring.get("reason").asText()).isEqualTo("CALLBACK");
        String callId = ring.get("callId").asText();

        // Flashing again while it rings doesn't ring twice
        send(post("/api/voice/flash").contentType(MediaType.APPLICATION_JSON).content("{\"phone\":\"" + HERO_PHONE + "\"}"), 200);
        assertThat(send(get("/api/demo/phones/" + HERO_PHONE + "/incoming"), 200).get("callId").asText()).isEqualTo(callId);

        // Keys before answering are refused
        send(post("/api/voice/calls/" + callId + "/input").contentType(MediaType.APPLICATION_JSON).content("{\"digits\":\"1\"}"), 409);

        JsonNode menu = send(post("/api/voice/calls/" + callId + "/answer"), 200);
        assertThat(menu.get("state").asText()).isEqualTo("MAIN_MENU");
        assertThat(keys(menu)).containsExactly("main.welcome", "main.keys", "main.menu");
        assertThat(send(get("/api/demo/phones/" + HERO_PHONE + "/incoming"), 200).get("ringing").asBoolean()).isFalse();
        send(post("/api/voice/calls/" + callId + "/answer"), 409);
    }

    @Test
    void decliningARingingCallStopsIt() throws Exception {
        send(post("/api/voice/flash").contentType(MediaType.APPLICATION_JSON).content("{\"phone\":\"" + HERO_PHONE + "\"}"), 200);
        String callId = send(get("/api/demo/phones/" + HERO_PHONE + "/incoming"), 200).get("callId").asText();
        send(post("/api/voice/calls/" + callId + "/hangup"), 200);
        assertThat(send(get("/api/demo/phones/" + HERO_PHONE + "/incoming"), 200).get("ringing").asBoolean()).isFalse();
        send(post("/api/voice/calls/" + callId + "/hangup"), 200); // twice is fine
    }

    @Test
    void flashFromANumberWithNoWalletIsRefused() throws Exception {
        JsonNode e = send(post("/api/voice/flash").contentType(MediaType.APPLICATION_JSON).content("{\"phone\":\"0249999999\"}"), 404);
        assertThat(e.get("code").asText()).isEqualTo("WALLET_NOT_FOUND");
    }

    @Test
    void theAfricasTalkingWebhookDoesNotExistInBrowserMode() throws Exception {
        // Only with VOICE_MODE=africastalking: otherwise nobody could use it to answer a call ringing for someone else
        mvc.perform(post("/api/voice/at").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("sessionId", "x").param("isActive", "1").param("direction", "Outbound")
                .param("destinationNumber", HERO_PHONE)).andExpect(status().isNotFound());
    }

    @Test
    void unknownAndEndedCallsUseTheErrorShape() throws Exception {
        JsonNode e = send(post("/api/voice/calls/c_nope/input").contentType(MediaType.APPLICATION_JSON).content("{\"digits\":\"1\"}"), 404);
        assertThat(e.get("success").asBoolean()).isFalse();
        assertThat(e.get("code").asText()).isEqualTo("CALL_NOT_FOUND");

        JsonNode s = call(HERO_PHONE);
        send(post("/api/voice/calls/" + s.get("callId").asText() + "/hangup"), 200);
        assertThat(send(post("/api/voice/calls/" + s.get("callId").asText() + "/input").contentType(MediaType.APPLICATION_JSON)
                .content("{\"digits\":\"1\"}"), 409).get("code").asText()).isEqualTo("CALL_ENDED");
    }

    @Test
    void starRepeatsEvenWhileTypingAndThrowsAwayWhatWasTyped() throws Exception {
        JsonNode s = press(press(call(HERO_PHONE), "2"), HELPER_PHONE);
        JsonNode again = press(s, "*");
        assertThat(again.get("state").asText()).isEqualTo("SEND_AMOUNT");
        assertThat(keys(again)).containsExactly("send.enter_amount");
        s = press(press(again, "30"), "1");
        JsonNode pinAgain = press(s, "*");
        assertThat(pinAgain.get("state").asText()).isEqualTo("PIN");
        assertThat(keys(pinAgain)).containsExactly("pin.enter");
        assertThat(walletService.balance(HERO_PHONE)).isEqualByComparingTo("280");
    }

    @Test
    void zeroGivesHelpOnEveryMenuButIsADigitWhileTyping() throws Exception {
        JsonNode s = call(HERO_PHONE);
        JsonNode h = press(s, "0");
        assertThat(h.get("state").asText()).isEqualTo("MAIN_MENU");
        assertThat(keys(h)).containsExactly("help.main", "main.menu");
        assertThat(keys(press(press(press(s, "1"), "1234"), "0"))).containsExactly("help.info", "balance.say");
        JsonNode rb = press(press(press(press(s, "#"), "2"), HELPER_PHONE), "30");
        assertThat(keys(press(rb, "0"))).containsExactly("help.readback", "send.readback");
        // 0 at the PIN is just a digit: a wrong PIN, not help
        JsonNode pin = press(rb, "1");
        assertThat(text(press(pin, "0000"))).startsWith("That PIN is not right");
    }

    @Test
    void threeWrongKeysInARowAddTheHelpButNeverHangUp() throws Exception {
        JsonNode s = call(HERO_PHONE);
        assertThat(keys(press(s, "7"))).containsExactly("common.invalid", "main.menu");
        assertThat(keys(press(s, "8"))).containsExactly("common.invalid", "main.menu");
        JsonNode third = press(s, "6");
        assertThat(keys(third)).containsExactly("common.invalid", "help.main", "main.menu");
        assertThat(third.get("end").asBoolean()).isFalse();
        // the count starts again
        assertThat(keys(press(s, "7"))).containsExactly("common.invalid", "main.menu");
    }

    @Test
    void theFirstCallAsksForTheLanguageAndRemembersIt() throws Exception {
        JsonNode s = call(PARTIAL_PHONE);   // Issahaku has never chosen
        assertThat(s.get("state").asText()).isEqualTo("LANGUAGE_FIRST");
        assertThat(keys(s)).containsExactly("lang.first");
        assertThat(text(s)).isEqualTo("Welcome to TideWise. Press 1 for English, or 2 for Dagbani.");
        assertThat(keys(press(s, "0"))).containsExactly("help.language", "lang.first");
        assertThat(keys(press(s, "5"))).containsExactly("common.invalid", "lang.first");

        JsonNode offer = press(s, "2");
        assertThat(offer.get("state").asText()).isEqualTo("PRACTICE_OFFER");
        assertThat(offer.get("lang").asText()).isEqualTo("dag");
        JsonNode menu = silence(offer);   // skip the practice
        assertThat(menu.get("state").asText()).isEqualTo("MAIN_MENU");
        assertThat(menu.get("lang").asText()).isEqualTo("dag");
        assertThat(keys(menu)).containsExactly("main.welcome", "main.keys", "main.menu");
        assertThat(text(menu)).startsWith("Welcome to TideWise, Issahaku.");

        JsonNode next = call(PARTIAL_PHONE);
        assertThat(next.get("state").asText()).isEqualTo("MAIN_MENU");
        assertThat(next.get("lang").asText()).isEqualTo("dag");
    }

    @Test
    void balanceNeedsThePinOncePerCall() throws Exception {
        JsonNode s = press(call(HERO_PHONE), "1");
        assertThat(s.get("state").asText()).isEqualTo("PIN");
        assertThat(keys(s)).containsExactly("pin.enter_view");
        assertThat(s.get("input").get("secret").asBoolean()).isTrue();
        assertThat(text(s)).doesNotContain("280");

        s = press(s, "1234");
        assertThat(s.get("state").asText()).isEqualTo("BALANCE");
        assertThat(text(s)).startsWith("Your balance is 280 cedis.");

        // The rest of this call: no PIN again for balance or history
        s = press(s, "9");
        assertThat(s.get("state").asText()).isEqualTo("HISTORY");
        s = press(press(s, "#"), "1");
        assertThat(s.get("state").asText()).isEqualTo("BALANCE");

        // A new call asks again
        assertThat(press(call(HERO_PHONE), "9").get("state").asText()).isEqualTo("PIN");
        assertThat(String.join("\n", bodies)).doesNotContain("1234");
    }

    @Test
    void aWrongPinNeverRevealsTheBalanceAndSharesTheLockWithPayments() throws Exception {
        JsonNode s = press(call(HERO_PHONE), "1");
        s = press(s, "8642");
        assertThat(s.get("state").asText()).isEqualTo("PIN");
        assertThat(keys(s)).containsExactly("pin.wrong", "pin.enter_view");
        assertThat(text(s)).startsWith("That PIN is not right, you have 2 tries left.");
        // one wrong try while sending, in another call: the same count
        JsonNode send = press(press(press(press(call(HERO_PHONE), "2"), HELPER_PHONE), "10"), "1");
        assertThat(text(press(send, "8642"))).startsWith("That PIN is not right, you have 1 try left.");
        s = press(s, "8642");
        assertThat(s.get("state").asText()).isEqualTo("PIN_LOCKED");
        assertThat(s.get("end").asBoolean()).isTrue();
        String all = String.join("\n", bodies);
        assertThat(all).doesNotContain("8642").doesNotContain("280 cedis");
    }

    @Test
    void hashAloneAtTheBalancePinGoesBack() throws Exception {
        JsonNode s = press(press(call(HERO_PHONE), "1"), "#");
        assertThat(s.get("state").asText()).isEqualTo("MAIN_MENU");
        assertThat(keys(s)).containsExactly("main.menu");
    }

    @Test
    void aRightPinWhileSendingAlsoOpensTheBalance() throws Exception {
        JsonNode s = press(press(press(press(call(HERO_PHONE), "2"), HELPER_PHONE), "30"), "1");
        s = press(s, "1234");
        assertThat(keys(s)).containsExactly("send.done", "main.menu");
        s = press(s, "1");
        assertThat(s.get("state").asText()).isEqualTo("BALANCE");
        assertThat(text(s)).startsWith("Your balance is 250 cedis.");
    }

    @Test
    void moneyValuesCarryAnAmountForNumberRecordings() throws Exception {
        JsonNode bal = press(press(call(HERO_PHONE), "1"), "1234");
        JsonNode parts = bal.get("say").get(0).get("parts");
        assertThat(parts.get(1).get("text").asText()).isEqualTo("280 cedis");
        assertThat(parts.get(1).get("amount").asText()).isEqualTo("280.00");
        assertThat(parts.get(0).has("amount")).isFalse();

        JsonNode rb = press(press(press(press(press(bal, "*"), "#"), "2"), HELPER_PHONE), "30");
        JsonNode rbParts = rb.get("say").get(0).get("parts");
        assertThat(rbParts.get(1).get("amount").asText()).isEqualTo("30.00");
        // a name is text only
        assertThat(rbParts.get(3).get("text").asText()).isEqualTo("Rabi Abdulai");
        assertThat(rbParts.get(3).has("amount")).isFalse();
    }
}
