package dev.barrikeit.model.domain;

import dev.barrikeit.core.springframework.data.entity.GenericMappedEntity;
import dev.barrikeit.util.constants.EntityConstants;
import jakarta.persistence.AssociationOverride;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.experimental.SuperBuilder;
import org.hibernate.annotations.BatchSize;

@SuperBuilder(toBuilder = true)
@AllArgsConstructor
@NoArgsConstructor
@Getter
@Setter
@Entity
@Table(name = EntityConstants.USER_SECURITY)
@BatchSize(size = EntityConstants.BATCH_SIZE)
@AttributeOverride(
    name = EntityConstants.ID,
    column = @Column(name = EntityConstants.ID_USER, nullable = false, updatable = false))
@AssociationOverride(
    name = EntityConstants.MAPS_ID,
    joinColumns = @JoinColumn(name = EntityConstants.ID_USER, nullable = false, updatable = false))
public class UserSecurity extends GenericMappedEntity<UUID, User> {

  @Column(
      name = EntityConstants.REGISTRATION_DATE,
      columnDefinition = EntityConstants.DATE_COLUMN_DEFINITION)
  private OffsetDateTime registrationDate;

  @Column(name = EntityConstants.VERIFICATION_TOKEN, length = 20)
  private String verificationToken;

  @Column(
      name = EntityConstants.VERIFICATION_EXPIRES_AT,
      columnDefinition = EntityConstants.DATE_COLUMN_DEFINITION)
  private OffsetDateTime verificationExpiresAt;

  @Column(
      name = EntityConstants.VERIFICATION_RESENT_AT,
      columnDefinition = EntityConstants.DATE_COLUMN_DEFINITION)
  private OffsetDateTime verificationResentAt;

  /** The SHA-256 of the code. */
  @Column(name = EntityConstants.RESET_CODE, length = 64, unique = true)
  private String resetCode;

  @Column(
      name = EntityConstants.RESET_CODE_EXPIRES_AT,
      columnDefinition = EntityConstants.DATE_COLUMN_DEFINITION)
  private OffsetDateTime resetCodeExpiresAt;

  @Column(
      name = EntityConstants.RESET_CODE_SENT_AT,
      columnDefinition = EntityConstants.DATE_COLUMN_DEFINITION)
  private OffsetDateTime resetCodeSentAt;

  @NotNull
  @Column(name = EntityConstants.ENABLED, nullable = false)
  private boolean enabled = false;

  @NotNull
  @Column(name = EntityConstants.LOGIN_ATTEMPTS, nullable = false)
  private Integer loginAttempts = 0;

  @Column(
      name = EntityConstants.LOGIN_DATE,
      columnDefinition = EntityConstants.DATE_COLUMN_DEFINITION)
  private OffsetDateTime loginDate;

  /** Set by too many failed logins. Apart from a ban, which only an administrator sets and lifts. */
  @Column(
      name = EntityConstants.LOCKED_UNTIL,
      columnDefinition = EntityConstants.DATE_COLUMN_DEFINITION)
  private OffsetDateTime lockedUntil;

  @NotNull
  @Column(name = EntityConstants.BANNED, nullable = false)
  private boolean banned = false;

  @Column(
      name = EntityConstants.BAN_DATE,
      columnDefinition = EntityConstants.DATE_COLUMN_DEFINITION)
  private OffsetDateTime banDate;

  @Column(name = EntityConstants.BAN_REASON)
  private String banReason;

  public void cancelVerificationCode() {
    verificationToken = null;
    verificationExpiresAt = null;
  }

  /**
   * Whether nobody has verified it, and no administrator has enabled, disabled or banned it: all of
   * that cancels the code. Only such an account can be deleted, which cannot be undone, so whatever is
   * missing or unclear means no. It has to be asked with the account locked.
   */
  public boolean isUnverifiedAt(OffsetDateTime now) {
    return !enabled
        && verificationToken != null
        && !banned
        && loginDate == null
        && registrationDate != null
        && !registrationDate.isAfter(now);
  }

  /**
   * Whether the verification code has stopped working. Those from before {@code V1_5} have no expiry
   * date and don't work. None does once the account is old enough to be deleted.
   */
  public boolean isCodeExpiredAt(OffsetDateTime now, Duration retention) {
    return verificationExpiresAt == null
        || !verificationExpiresAt.isAfter(now)
        || registrationDate != null && !registrationDate.plus(retention).isAfter(now);
  }

  /** Whether failed logins keep it locked. It says nothing about a ban. */
  public boolean isLockedAt(OffsetDateTime now) {
    return lockedUntil != null && lockedUntil.isAfter(now);
  }

  /** Ends the lock of the failed logins, and counts them from 0 again. Never lifts a ban. */
  public void unlock() {
    loginAttempts = 0;
    lockedUntil = null;
  }

  public void cancelResetCode() {
    resetCode = null;
    resetCodeExpiresAt = null;
  }

  @Override
  public String toString() {
    return "UserSecurity{" + "id=" + id + '}';
  }
}
