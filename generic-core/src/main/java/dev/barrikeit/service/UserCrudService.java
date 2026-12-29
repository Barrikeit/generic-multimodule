package dev.barrikeit.service;

import dev.barrikeit.config.ApplicationProperties;
import dev.barrikeit.model.domain.Role;
import dev.barrikeit.model.domain.User;
import dev.barrikeit.model.domain.UserSecurity;
import dev.barrikeit.model.repository.RoleRepository;
import dev.barrikeit.model.repository.UserRepository;
import dev.barrikeit.core.security.service.UserSessionService;
import dev.barrikeit.core.service.base.GenericCrudService;
import dev.barrikeit.service.dto.UserDto;
import dev.barrikeit.service.mapper.UserMapper;
import dev.barrikeit.core.util.TimeUtil;
import dev.barrikeit.core.util.VerificationCode;
import dev.barrikeit.util.constants.ExceptionConstants;
import dev.barrikeit.util.enums.EmailType;
import dev.barrikeit.core.exception.BadRequestException;
import dev.barrikeit.core.exception.NotFoundException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
public class UserCrudService extends GenericCrudService<User, UUID, UserDto> {
  private final UserRepository repository;
  private final UserMapper mapper;

  private final RoleRepository roleRepository;
  private final UserSessionService sessionService;
  private final UnverifiedAccountService unverifiedAccounts;
  private final ApplicationProperties.AccountProperties accountProperties;
  private final PasswordEncoder passwordEncoder =
      PasswordEncoderFactories.createDelegatingPasswordEncoder();

  // Optional: EmailService only exists when mail is configured (@ConditionalOnProperty mail.host).
  private final Optional<EmailService> emailService;

  public UserCrudService(
      UserRepository repository,
      UserMapper mapper,
      RoleRepository roleRepository,
      UserSessionService sessionService,
      UnverifiedAccountService unverifiedAccounts,
      ApplicationProperties.AccountProperties accountProperties,
      Optional<EmailService> emailService) {
    super(repository, mapper);
    this.repository = repository;
    this.mapper = mapper;
    this.roleRepository = roleRepository;
    this.sessionService = sessionService;
    this.unverifiedAccounts = unverifiedAccounts;
    this.accountProperties = accountProperties;
    this.emailService = emailService;
  }

  /** Like core's, with a translated error. */
  @Override
  @Transactional(readOnly = true)
  public UserDto find(UUID id) {
    return mapper.toDto(findUser(id));
  }

  @Transactional(readOnly = true)
  public UserDto findByUsername(final String username) {
    User user = findEntityByUsername(username);
    return mapper.toDto(user);
  }

  private User findEntityByUsername(final String username) {
    return repository
        .findByUsernameEqualsIgnoreCase(username)
        .orElseThrow(() -> new NotFoundException(ExceptionConstants.ERROR_NOT_FOUND, username));
  }

  /**
   * Registers a user, disabled until its verification code is used. The code is in the returned
   * DTO, but never in its JSON. An account with the same email that nobody verified in time is
   * deleted, and stays if this fails.
   */
  @Override
  @Transactional
  public UserDto save(UserDto dto) {
    Optional<UUID> replaced = unverifiedAccounts.deleteIfCodeExpired(dto.getEmail());
    rejectTaken(dto);
    User user = new User();
    if (isPasswordTooLong(dto.getPassword())) {
      throw new BadRequestException(ExceptionConstants.ERROR_USER_PASSWORD_TOO_LONG);
    }
    validateRoles(dto, user);
    mapper.updateEntity(dto, user);
    user.setPassword(passwordEncoder.encode(dto.getPassword()));

    UserSecurity security = new UserSecurity();
    security.setRegistrationDate(TimeUtil.offsetDateTimeNow());
    Duration validity = accountProperties.getVerificationCodeValidity();
    setNewVerificationCode(security, validity);
    security.setOwner(user);
    user.setSecurity(security);

    // flush: a value that the entity does not accept is then a 400, and no email is sent
    UserDto registeredUserDto = mapper.toDto(repository.saveAndFlush(user));
    replaced.ifPresent(
        old ->
            log.info(
                "User {} replaces the unverified account {}", registeredUserDto.getId(), old));
    emailService.ifPresent(
        es ->
            es.sendCode(
                registeredUserDto,
                EmailType.REGISTER_USER,
                security.getVerificationToken(),
                validity));
    return registeredUserDto;
  }

  /** Whether another account has the username or the email is an error, as in {@link #save}. */
  @Transactional(readOnly = true)
  public void rejectTaken(UserDto dto) {
    validateUsername(dto);
    validateEmail(dto, new User());
  }

  /**
   * How long a new verification code would work. It never outlives the account, which is deleted some
   * time after its registration: if there is less left than usual, whole hours, or minutes for less
   * than one, because the email says it. Zero or negative if it is too late for another code.
   */
  public Duration getNewCodeValidity(UserSecurity security) {
    Duration validity = accountProperties.getVerificationCodeValidity();
    if (security.getRegistrationDate() == null) {
      return validity; // never deleted
    }
    Duration left =
        Duration.between(
            TimeUtil.offsetDateTimeNow(),
            security.getRegistrationDate().plus(accountProperties.getUnverifiedRetention()));
    if (left.compareTo(validity) >= 0) {
      return validity;
    }
    return left.truncatedTo(left.toHours() > 0 ? ChronoUnit.HOURS : ChronoUnit.MINUTES);
  }

  /** One that no other account is waiting for: the code alone says which account to verify. */
  public void setNewVerificationCode(UserSecurity security, Duration validity) {
    String code;
    do {
      code = VerificationCode.random();
    } while (repository.existsBySecurityVerificationToken(code));
    security.setVerificationToken(code);
    security.setVerificationExpiresAt(TimeUtil.offsetDateTimeNow().plus(validity));
  }

  /** Changes the data of the user, but not its security: see the methods below. */
  @Override
  @Transactional
  public UserDto update(UUID code, UserDto dto) {
    User user =
        repository
            .findCredentialsByUsername(dto.getUsername())
            .map(found -> lockUser(found.getId())) // saving also writes the password
            .orElseThrow(
                () ->
                    new BadRequestException(
                        ExceptionConstants.ERROR_NOT_FOUND, dto.getUsername()));
    validateEmail(dto, user);
    validateRoles(dto, user);
    mapper.updateEntity(dto, user);
    return saveAndNotify(user, EmailType.UPDATED_USER);
  }

  @Transactional
  public UserDto enable(UUID id) {
    User user = lockUser(id);
    user.getSecurity().setEnabled(true);
    user.getSecurity().cancelVerificationCode();
    return saveAndNotify(user, EmailType.ENABLED_USER);
  }

  /** Also ends the sessions of the user, which closes its sockets in generic-ws. */
  @Transactional
  public UserDto disable(UUID id) {
    User user = findOtherUser(id);
    user.getSecurity().setEnabled(false);
    user.getSecurity().cancelVerificationCode(); // or the user could enable the account again
    user.getSecurity().cancelResetCode();
    sessionService.revokeAll(id);
    return saveAndNotify(user, EmailType.DISABLED_USER);
  }

  /** Also ends the sessions of the user, which closes its sockets in generic-ws. */
  @Transactional
  public UserDto ban(UUID id, String reason) {
    User user = findOtherUser(id);
    user.getSecurity().setBanned(true);
    user.getSecurity().setBanDate(TimeUtil.offsetDateTimeNow());
    user.getSecurity().setBanReason(reason);
    user.getSecurity().cancelVerificationCode();
    user.getSecurity().cancelResetCode();
    sessionService.revokeAll(id);
    return saveAndNotify(user, EmailType.BANNED_USER);
  }

  /** Lifts a ban by an administrator, and the lock of too many failed logins. */
  @Transactional
  public UserDto unban(UUID id) {
    User user = lockUser(id);
    user.getSecurity().setBanned(false);
    user.getSecurity().setBanDate(null);
    user.getSecurity().setBanReason(null);
    user.getSecurity().unlock();
    return saveAndNotify(user, EmailType.UNBANNED_USER);
  }

  private UserDto saveAndNotify(User user, EmailType emailType) {
    UserDto dto = mapper.toDto(repository.save(user));
    sendEmail(dto, emailType);
    return dto;
  }

  private void sendEmail(UserDto user, EmailType emailType) {
    emailService.ifPresent(es -> es.sendEmail(user, emailType));
  }

  /** BCrypt only reads the first 72 bytes of a password, which are not the same as characters. */
  public static boolean isPasswordTooLong(String password) {
    return password != null && password.getBytes(StandardCharsets.UTF_8).length > 72;
  }

  private User findUser(UUID id) {
    return repository
        .findById(id)
        .orElseThrow(() -> new NotFoundException(ExceptionConstants.ERROR_NOT_FOUND, id));
  }

  /** The user, which nobody else can change until the transaction ends. */
  private User lockUser(UUID id) {
    repository.lockSecurity(id);
    return findUser(id);
  }

  /** Nobody can disable or ban themselves. Over HTTP, the name of the login is the user's id. */
  private User findOtherUser(UUID id) {
    Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
    if (authentication != null && id.toString().equals(authentication.getName())) {
      throw new BadRequestException(ExceptionConstants.ERROR_USER_DEACTIVATE_HIMSELF);
    }
    return lockUser(id);
  }

  private void validateUsername(UserDto dto) {
    if (repository.findByUsernameEqualsIgnoreCase(dto.getUsername()).isPresent()) {
      throw new BadRequestException(ExceptionConstants.ERROR_USER_NAME_ALREADY_EXISTS);
    }
  }

  /** The email can be the user's own. */
  private void validateEmail(UserDto dto, User user) {
    repository
        .findByEmailEqualsIgnoreCase(dto.getEmail())
        .filter(owner -> !owner.equals(user))
        .ifPresent(
            owner -> {
              throw new BadRequestException(ExceptionConstants.ERROR_USER_EMAIL_ALREADY_EXISTS);
            });
  }

  private void validateRoles(UserDto dto, User user) {
    if (!dto.getRoles().isEmpty()) {
      Set<Role> roles =
          dto.getRoles().stream()
              .map(
                  role ->
                      roleRepository
                          .findByCode(role.getCode())
                          .orElseThrow(
                              () ->
                                  new NotFoundException(
                                      ExceptionConstants.ERROR_NOT_FOUND, role.getCode())))
              .collect(Collectors.toSet());
      user.getRoles().clear();
      user.getRoles().addAll(roles);
    }
  }
}
