package com.ebanx.ipkiss.model;

public record DepositResponse(AccountBalance destination) implements EventResponse {
}
