package com.ebanx.ipkiss.model;

public sealed interface EventResponse permits DepositResponse, WithdrawResponse, TransferResponse {
}
