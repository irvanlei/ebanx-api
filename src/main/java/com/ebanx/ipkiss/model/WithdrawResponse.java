package com.ebanx.ipkiss.model;

public record WithdrawResponse(AccountBalance origin) implements EventResponse {
}
