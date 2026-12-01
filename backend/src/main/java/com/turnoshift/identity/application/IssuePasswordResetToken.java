package com.turnoshift.identity.application;

import com.turnoshift.identity.domain.EmailNormalizer;
import com.turnoshift.identity.domain.LoginInputValidator;
import com.turnoshift.identity.domain.PasswordResetTokenRepository;
import com.turnoshift.identity.domain.PasswordResetTokenEmission;
import com.turnoshift.identity.domain.ResetTokenPurpose;
import com.turnoshift.identity.domain.SecureTokenGenerator;
import com.turnoshift.identity.domain.TokenDataAccessException;
import com.turnoshift.identity.domain.UserSetupEligibility;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Emite enlaces de recuperación de un solo uso para cuentas activas ya configuradas. */
@Service
public class IssuePasswordResetToken {
    public static final Duration PASSWORD_RESET_TTL = Duration.ofMinutes(30);

    private final PasswordResetTokenRepository repository;
    private final SecureTokenGenerator tokenGenerator;
    private final Clock clock;

    public IssuePasswordResetToken(PasswordResetTokenRepository repository, SecureTokenGenerator tokenGenerator, Clock clock) {
        this.repository = Objects.requireNonNull(repository);
        this.tokenGenerator = Objects.requireNonNull(tokenGenerator);
        this.clock = Objects.requireNonNull(clock);
    }

    @Transactional
    public Optional<PasswordResetTokenEmission> issue(String organizationCode, String email) {
        if (organizationCode == null || email == null) return Optional.empty();
        String normalizedOrg = LoginInputValidator.normalizeOrgCode(organizationCode);
        String normalizedEmail = EmailNormalizer.normalizar(email);
        Optional<UserSetupEligibility> eligibility = repository.findEligibilityForPasswordReset(normalizedOrg, normalizedEmail);
        if (eligibility.isEmpty() || !eligibility.get().isEligibleForPasswordReset()) return Optional.empty();

        UserSetupEligibility user = eligibility.get();
        Instant now = clock.instant();
        Instant expiresAt = now.plus(PASSWORD_RESET_TTL);
        repository.revokeUnconsumedTokens(user.organizationId(), user.userId(), ResetTokenPurpose.PASSWORD_RESET, now);

        String rawToken = tokenGenerator.generateRawToken();
        repository.insertToken(UUID.randomUUID(), user.organizationId(), user.userId(),
                tokenGenerator.computeSha256(rawToken), ResetTokenPurpose.PASSWORD_RESET, expiresAt, now);
        return Optional.of(new PasswordResetTokenEmission(user.organizationId(), user.userId(), rawToken, expiresAt));
    }
}
