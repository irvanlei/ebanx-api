package com.ebanx.ipkiss.controller;

import com.ebanx.ipkiss.model.EventRequest;
import com.ebanx.ipkiss.service.AccountService;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.OptionalLong;

@RestController
public class LedgerController {

    private final AccountService accountService;

    public LedgerController(AccountService accountService) {
        this.accountService = accountService;
    }

    @PostMapping(value = "/reset", produces = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<String> reset() {
        accountService.reset();
        return ResponseEntity.ok("OK");
    }

    @GetMapping(value = "/balance", produces = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<String> balance(@RequestParam(name = "account_id", required = false) String accountId) {
        OptionalLong result = accountService.getBalance(accountId);
        if (result.isPresent()) {
            return ResponseEntity.ok(String.valueOf(result.getAsLong()));
        }
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .contentType(MediaType.TEXT_PLAIN)
                .body("0");
    }

    @PostMapping(value = "/event", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> event(@RequestBody EventRequest request) {
        return accountService.processEvent(request)
                .<ResponseEntity<?>>map(response -> ResponseEntity.status(HttpStatus.CREATED)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(response))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND)
                        .contentType(MediaType.TEXT_PLAIN)
                        .body("0"));
    }
}
