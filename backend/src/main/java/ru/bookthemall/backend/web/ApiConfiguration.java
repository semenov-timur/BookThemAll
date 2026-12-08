package ru.bookthemall.backend.web;

import java.time.Clock;
import java.time.ZoneId;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import ru.bookthemall.backend.application.BookingApplicationService;
import ru.bookthemall.backend.persistence.InMemoryBookingRepository;
import ru.bookthemall.backend.ports.AppointmentRepository;
import ru.bookthemall.backend.ports.BookingTransaction;
import ru.bookthemall.backend.ports.CatalogRepository;
import ru.bookthemall.backend.ports.WorkIntervalRepository;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.json.JsonMapper;

@Configuration
public class ApiConfiguration {

  @Bean
  @Profile("memory")
  InMemoryBookingRepository memoryRepository() {
    return new InMemoryBookingRepository(
        List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
  }

  @Bean
  @Profile("memory")
  BookingTransaction memoryBookingTransaction() {
    return BookingTransaction.direct();
  }

  @Bean
  @Profile("postgres")
  BookingTransaction postgresBookingTransaction(PlatformTransactionManager manager) {
    TransactionTemplate template = new TransactionTemplate(manager);
    return new BookingTransaction() {
      @Override
      public <T> T execute(Supplier<T> action) {
        return template.execute(status -> action.get());
      }
    };
  }

  @Bean
  ZoneId organizationTimeZone(@Value("${bookthemall.timezone}") String timezone) {
    return ZoneId.of(timezone);
  }

  @Bean
  Clock bookingClock() {
    return Clock.systemUTC();
  }

  @Bean
  BookingApplicationService bookingApplicationService(
      CatalogRepository catalog, WorkIntervalRepository schedule,
      AppointmentRepository appointments, Clock clock, ZoneId timezone, BookingTransaction transaction) {
    return new BookingApplicationService(catalog, schedule, appointments, clock, timezone, transaction);
  }

  @Bean
  ServiceAuthenticationInterceptor serviceAuthentication(
      CatalogRepository catalog, @Value("${bookthemall.service-token}") String token) {
    return new ServiceAuthenticationInterceptor(catalog, token);
  }

  @Bean
  WebMvcConfigurer authenticationConfigurer(ServiceAuthenticationInterceptor interceptor) {
    return new WebMvcConfigurer() {
      @Override
      public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(interceptor)
            .addPathPatterns("/api/v1/**")
            .excludePathPatterns("/api/v1/health");
      }
    };
  }

  @Bean
  public JsonMapper jsonMapper() {
    return JsonMapper.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
        .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
        .build();
  }
}
