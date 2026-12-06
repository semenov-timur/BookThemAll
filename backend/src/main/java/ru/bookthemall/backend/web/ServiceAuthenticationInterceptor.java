package ru.bookthemall.backend.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.web.servlet.HandlerInterceptor;
import ru.bookthemall.backend.errors.InvalidSlotException;
import ru.bookthemall.backend.ports.CatalogRepository;

/** Устанавливает клиента только после проверки служебной аутентификации. */
public final class ServiceAuthenticationInterceptor implements HandlerInterceptor {

  public static final String CLIENT_ID = "bookthemall.clientId";
  private static final String USER_HEADER = "X-Telegram-User-Id";
  private static final String BEARER_PREFIX = "Bearer ";

  private final CatalogRepository catalog;
  private final byte[] expectedToken;
  private final boolean configured;

  public ServiceAuthenticationInterceptor(CatalogRepository catalog, String token) {
    this.catalog = catalog;
    this.configured = token != null && token.matches("[!-~]+");
    this.expectedToken = configured ? token.getBytes(StandardCharsets.UTF_8) : new byte[0];
  }

  public boolean isConfigured() {
    return configured;
  }

  @Override
  public boolean preHandle(
      HttpServletRequest request, HttpServletResponse response, Object handler) {
    if (!configured) {
      throw new IllegalStateException("Служебная аутентификация не настроена.");
    }
    List<String> authorization = Collections.list(request.getHeaders(HttpHeaders.AUTHORIZATION));
    if (authorization.size() != 1 || !matchesToken(authorization.get(0))) {
      throw new UnauthenticatedException();
    }

    List<String> senders = Collections.list(request.getHeaders(USER_HEADER));
    if (senders.size() != 1 || !senders.get(0).matches("[0-9]+")) {
      throw new InvalidSlotException("Некорректный идентификатор отправителя.");
    }
    long telegramId;
    try {
      telegramId = Long.parseLong(senders.get(0));
    } catch (NumberFormatException exception) {
      throw new InvalidSlotException("Некорректный идентификатор отправителя.");
    }
    if (telegramId <= 0) {
      throw new InvalidSlotException("Некорректный идентификатор отправителя.");
    }
    request.setAttribute(CLIENT_ID, catalog.getOrCreateClient(telegramId).id());
    return true;
  }

  private boolean matchesToken(String authorization) {
    if (!authorization.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
      return false;
    }
    byte[] presented = authorization.substring(BEARER_PREFIX.length())
        .getBytes(StandardCharsets.UTF_8);
    return MessageDigest.isEqual(expectedToken, presented);
  }

  static final class UnauthenticatedException extends RuntimeException {}
}
