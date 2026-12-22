package com.ebanx.ipkiss.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Iterator;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LedgerControllerIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    private HttpClient httpClient;

    @BeforeEach
    void setUp() throws Exception {
        httpClient = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        HttpResponse<String> reset = send("POST", "/reset", "");
        assertEquals(200, reset.statusCode());
        assertEquals("OK", reset.body());
    }

    @Test
    void fullSequentialIpkissSuiteReplay() throws Exception {
        // 1. POST /reset -> 200 OK, text/plain, "OK"
        HttpResponse<String> r1 = send("POST", "/reset", "");
        assertPlainText(r1, 200, "OK");

        // 2. GET /balance?account_id=1234 -> 404 Not Found, text/plain, "0"
        HttpResponse<String> r2 = send("GET", "/balance?account_id=1234", null);
        assertPlainText(r2, 404, "0");

        // 3. POST /event deposit 100 += 10 -> 201 Created, JSON
        HttpResponse<String> r3 = send("POST", "/event",
                "{\"type\":\"deposit\", \"destination\":\"100\", \"amount\":10}");
        assertSingleAccountJson(r3, 201, "destination", "100", 10L);

        // 4. POST /event deposit 100 += 10 -> 201 Created, JSON
        HttpResponse<String> r4 = send("POST", "/event",
                "{\"type\":\"deposit\", \"destination\":\"100\", \"amount\":10}");
        assertSingleAccountJson(r4, 201, "destination", "100", 20L);

        // 5. GET /balance?account_id=100 -> 200 OK, text/plain, "20"
        HttpResponse<String> r5 = send("GET", "/balance?account_id=100", null);
        assertPlainText(r5, 200, "20");

        // 6. POST /event withdraw missing 200 -> 404 Not Found, text/plain, "0"
        HttpResponse<String> r6 = send("POST", "/event",
                "{\"type\":\"withdraw\", \"origin\":\"200\", \"amount\":10}");
        assertPlainText(r6, 404, "0");

        // 7. POST /event withdraw 100 -= 5 -> 201 Created, JSON
        HttpResponse<String> r7 = send("POST", "/event",
                "{\"type\":\"withdraw\", \"origin\":\"100\", \"amount\":5}");
        assertSingleAccountJson(r7, 201, "origin", "100", 15L);

        // 8. POST /event transfer 100 -> 300 (15) -> 201 Created, JSON
        HttpResponse<String> r8 = send("POST", "/event",
                "{\"type\":\"transfer\", \"origin\":\"100\", \"amount\":15, \"destination\":\"300\"}");
        assertTransferJson(r8, "100", 0L, "300", 15L);

        // 9. POST /event transfer missing 200 -> 300 -> 404 Not Found, text/plain, "0"
        HttpResponse<String> r9 = send("POST", "/event",
                "{\"type\":\"transfer\", \"origin\":\"200\", \"amount\":15, \"destination\":\"300\"}");
        assertPlainText(r9, 404, "0");

        // Verify zero-balance origin, credited destination, and uncreated missing origin
        assertPlainText(send("GET", "/balance?account_id=100", null), 200, "0");
        assertPlainText(send("GET", "/balance?account_id=300", null), 200, "15");
        assertPlainText(send("GET", "/balance?account_id=200", null), 404, "0");
    }

    @Test
    void insufficientBalanceOnWithdrawAndTransferReturns422AndPreservesState() throws Exception {
        assertSingleAccountJson(
                send("POST", "/event", "{\"type\":\"deposit\",\"destination\":\"100\",\"amount\":15}"),
                201, "destination", "100", 15L);

        // Withdraw exceeding balance -> 422 text/plain, balance stays 15
        HttpResponse<String> badWithdraw = send("POST", "/event",
                "{\"type\":\"withdraw\",\"origin\":\"100\",\"amount\":16}");
        assertPlainText(badWithdraw, 422, "Insufficient balance");
        assertPlainText(send("GET", "/balance?account_id=100", null), 200, "15");

        // Transfer to missing destination exceeding balance -> 422, origin unchanged, destination remains 404 "0"
        HttpResponse<String> badTransferMissingDest = send("POST", "/event",
                "{\"type\":\"transfer\",\"origin\":\"100\",\"destination\":\"300\",\"amount\":20}");
        assertPlainText(badTransferMissingDest, 422, "Insufficient balance");
        assertPlainText(send("GET", "/balance?account_id=100", null), 200, "15");
        assertPlainText(send("GET", "/balance?account_id=300", null), 404, "0");

        // Transfer to existing destination exceeding balance -> 422, neither balance changes
        assertSingleAccountJson(
                send("POST", "/event", "{\"type\":\"deposit\",\"destination\":\"200\",\"amount\":40}"),
                201, "destination", "200", 40L);
        HttpResponse<String> badTransferExistingDest = send("POST", "/event",
                "{\"type\":\"transfer\",\"origin\":\"100\",\"destination\":\"200\",\"amount\":20}");
        assertPlainText(badTransferExistingDest, 422, "Insufficient balance");
        assertPlainText(send("GET", "/balance?account_id=100", null), 200, "15");
        assertPlainText(send("GET", "/balance?account_id=200", null), 200, "40");

        // Self-transfer exceeding balance -> 422, origin balance unchanged
        HttpResponse<String> badSelfTransfer = send("POST", "/event",
                "{\"type\":\"transfer\",\"origin\":\"100\",\"destination\":\"100\",\"amount\":20}");
        assertPlainText(badSelfTransfer, 422, "Insufficient balance");
        assertPlainText(send("GET", "/balance?account_id=100", null), 200, "15");
    }

    @Test
    void resetWithJsonContentTypeAndEmptyBodySucceedsWithoutRedirect() throws Exception {
        send("POST", "/event", "{\"type\":\"deposit\",\"destination\":\"100\",\"amount\":50}");

        HttpResponse<String> reset = send("POST", "/reset", "");
        assertPlainText(reset, 200, "OK");

        HttpResponse<String> balanceAfterReset = send("GET", "/balance?account_id=100", null);
        assertPlainText(balanceAfterReset, 404, "0");
    }

    @Test
    void invalidPayloadsAndOverflowReturn400WithoutStackTraceAndLeaveStateUntouched() throws Exception {
        assertSingleAccountJson(
                send("POST", "/event", "{\"type\":\"deposit\",\"destination\":\"100\",\"amount\":25}"),
                201, "destination", "100", 25L);

        assertBadRequest("POST", "/event", "{not-json");
        assertBadRequest("POST", "/event", "{\"type\":\"\",\"destination\":\"100\",\"amount\":10}");
        assertBadRequest("POST", "/event", "{\"type\":\"   \",\"destination\":\"100\",\"amount\":10}");
        assertBadRequest("POST", "/event", "{\"type\":\"deposit\",\"destination\":\"100\",\"amount\":0}");
        assertBadRequest("POST", "/event", "{\"type\":\"withdraw\",\"origin\":\"100\",\"amount\":0}");
        assertBadRequest("POST", "/event", "{\"type\":\"transfer\",\"origin\":\"100\",\"destination\":\"200\",\"amount\":0}");
        assertBadRequest("POST", "/event", "{\"type\":\"deposit\",\"destination\":\"100\",\"amount\":-5}");
        assertBadRequest("POST", "/event", "{\"type\":\"deposit\",\"destination\":\"100\",\"amount\":10.5}");
        assertBadRequest("POST", "/event", "{\"type\":\"deposit\",\"destination\":\"100\",\"amount\":10.0}");
        assertBadRequest("POST", "/event", "{\"type\":\"deposit\",\"destination\":\"\",\"amount\":10}");

        assertPlainText(send("GET", "/balance?account_id=100", null), 200, "25");
        assertPlainText(send("GET", "/balance?account_id=200", null), 404, "0");

        HttpResponse<String> maxDeposit = send("POST", "/event",
                "{\"type\":\"deposit\",\"destination\":\"overflow\",\"amount\":" + Long.MAX_VALUE + "}");
        assertSingleAccountJson(maxDeposit, 201, "destination", "overflow", Long.MAX_VALUE);

        assertBadRequest("POST", "/event",
                "{\"type\":\"deposit\",\"destination\":\"overflow\",\"amount\":1}");
        assertPlainText(send("GET", "/balance?account_id=overflow", null), 200, String.valueOf(Long.MAX_VALUE));
    }

    @Test
    void getBalanceOnMissingAccountProducesNoSideEffects() throws Exception {
        assertPlainText(send("GET", "/balance?account_id=ghost", null), 404, "0");
        assertPlainText(send("GET", "/balance?account_id=ghost", null), 404, "0");
        assertPlainText(send("POST", "/event",
                "{\"type\":\"withdraw\",\"origin\":\"ghost\",\"amount\":1}"), 404, "0");
        assertPlainText(send("GET", "/balance?account_id=ghost", null), 404, "0");
    }

    @Test
    void missingAccountIdUnknownPathAndUnknownEventTypeReturn404Zero() throws Exception {
        assertPlainText(send("GET", "/balance", null), 404, "0");
        assertPlainText(send("GET", "/balance?account_id=", null), 404, "0");
        assertPlainText(send("GET", "/nonexistent", null), 404, "0");
        assertPlainText(send("POST", "/event", "{\"type\":\"unknown\",\"destination\":\"100\",\"amount\":10}"),
                404, "0");
        assertPlainText(send("GET", "/balance?account_id=100", null), 404, "0");
    }

    private HttpResponse<String> send(String method, String path, String body)
            throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(5))
                .header("Accept", "application/json, text/plain")
                .header("Content-Type", "application/json");
        if ("POST".equals(method)) {
            builder.POST(HttpRequest.BodyPublishers.ofString(body == null ? "" : body));
        } else {
            builder.GET();
        }
        HttpResponse<String> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        assertFalse(response.statusCode() >= 300 && response.statusCode() < 400,
                "Unexpected redirect status: " + response.statusCode());
        return response;
    }

    private void assertPlainText(HttpResponse<String> response, int expectedStatus, String expectedBody) {
        assertEquals(expectedStatus, response.statusCode());
        assertTrue(contentType(response).startsWith("text/plain"),
                "Expected text/plain Content-Type, got: " + contentType(response));
        assertEquals(expectedBody, response.body());
    }

    private void assertBadRequest(String method, String path, String body)
            throws IOException, InterruptedException {
        HttpResponse<String> response = send(method, path, body);
        assertEquals(400, response.statusCode());
        assertTrue(contentType(response).startsWith("text/plain"),
                "Expected text/plain Content-Type, got: " + contentType(response));
        assertFalse(response.body().contains("Exception"), "Body should not leak stack trace");
    }

    private void assertSingleAccountJson(
            HttpResponse<String> response,
            int expectedStatus,
            String key,
            String expectedId,
            long expectedBalance
    ) throws IOException {
        assertEquals(expectedStatus, response.statusCode());
        assertTrue(contentType(response).startsWith("application/json"),
                "Expected application/json Content-Type, got: " + contentType(response));
        assertFalse(response.body().contains(".0"), "Integer balance must not serialize with decimal point");

        JsonNode root = objectMapper.readTree(response.body());
        assertExactFields(root, Set.of(key));
        assertAccountNode(root.get(key), expectedId, expectedBalance);
    }

    private void assertTransferJson(
            HttpResponse<String> response,
            String originId,
            long originBalance,
            String destId,
            long destBalance
    ) throws IOException {
        assertEquals(201, response.statusCode());
        assertTrue(contentType(response).startsWith("application/json"),
                "Expected application/json Content-Type, got: " + contentType(response));
        assertFalse(response.body().contains(".0"), "Integer balances must not serialize with decimal point");

        JsonNode root = objectMapper.readTree(response.body());
        assertExactFields(root, Set.of("origin", "destination"));
        assertAccountNode(root.get("origin"), originId, originBalance);
        assertAccountNode(root.get("destination"), destId, destBalance);
    }

    private static void assertAccountNode(JsonNode accountNode, String expectedId, long expectedBalance) {
        assertTrue(accountNode != null && accountNode.isObject());
        assertExactFields(accountNode, Set.of("id", "balance"));
        assertTrue(accountNode.get("id").isTextual());
        assertEquals(expectedId, accountNode.get("id").asText());
        assertTrue(accountNode.get("balance").isIntegralNumber(),
                "Balance must be an integral JSON number");
        assertEquals(expectedBalance, accountNode.get("balance").longValue());
    }

    private static void assertExactFields(JsonNode node, Set<String> expectedFields) {
        assertEquals(expectedFields.size(), node.size(), "Unexpected JSON field count in: " + node);
        Iterator<String> fieldNames = node.fieldNames();
        while (fieldNames.hasNext()) {
            assertTrue(expectedFields.contains(fieldNames.next()), "Unexpected field in: " + node);
        }
    }

    private static String contentType(HttpResponse<?> response) {
        return response.headers().firstValue("Content-Type").orElse("");
    }
}
