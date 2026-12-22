package com.ebanx.ipkiss.model;

public record EventRequest(String type, String origin, String destination, Long amount) {
}
