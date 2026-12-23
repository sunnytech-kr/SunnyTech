package com.sunnytech.api.passkey.dto;

import java.time.Instant;

public record PasskeyItem(long id, String name, Instant createdAt, Instant lastUsedAt) {}
