package ru.bookthemall.backend.ports;

import java.time.Instant;
import java.util.List;
import ru.bookthemall.backend.domain.TimeInterval;
import ru.bookthemall.backend.domain.WorkInterval;

public interface WorkIntervalRepository {

  List<WorkInterval> findWorkIntervals(long specialistId);

  default List<WorkInterval> findWorkIntervals(long specialistId, Instant from, Instant to) {
    TimeInterval period = new TimeInterval(from, to);
    return findWorkIntervals(specialistId).stream()
        .filter(work -> work.interval().overlaps(period))
        .toList();
  }
}
