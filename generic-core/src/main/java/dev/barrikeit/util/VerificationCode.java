package dev.barrikeit.util;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/** The codes of the emails, which the user types to verify the account or to reset the password. */
public class VerificationCode {

  /** Without 0, O, 1, I and L, which look alike. */
  private static final String CHARACTERS = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";

  private static final int LENGTH = 8;
  private static final Pattern VALID = Pattern.compile("[" + CHARACTERS + "]{" + LENGTH + "}");
  private static final Pattern SEPARATORS = Pattern.compile("[\\s\\p{Z}-]+");
  private static final SecureRandom RANDOM = new SecureRandom();

  private VerificationCode() {
    throw new IllegalStateException("Utility class");
  }

  public static String random() {
    StringBuilder code = new StringBuilder(LENGTH);
    for (int i = 0; i < LENGTH; i++) {
      code.append(CHARACTERS.charAt(RANDOM.nextInt(CHARACTERS.length())));
    }
    return code.toString();
  }

  /** The code as it is stored, or empty if what the user typed cannot be one. */
  public static Optional<String> parse(String typed) {
    String code = SEPARATORS.matcher(typed).replaceAll("").toUpperCase(Locale.ROOT);
    return Optional.of(code).filter(VALID.asMatchPredicate());
  }

  /** SHA-256, for the codes that the database must not reveal. */
  public static String hash(String code) {
    try {
      byte[] hash =
          MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(hash);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e); // every Java has it
    }
  }
}
