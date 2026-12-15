package com.fmi.domain.auth.service.result;

import com.fmi.domain.auth.data.IssuedTokens;

public record RefreshResult(IssuedTokens issuedTokens, boolean isTemporaryPassword) {}
