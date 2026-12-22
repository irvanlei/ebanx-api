package com.ebanx.ipkiss.model;

public record TransferResponse(AccountBalance origin, AccountBalance destination) implements EventResponse {
}
