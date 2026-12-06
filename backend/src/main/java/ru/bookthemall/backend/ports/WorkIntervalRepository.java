package ru.bookthemall.backend.ports;

import java.util.List;
import ru.bookthemall.backend.domain.WorkInterval;

public interface WorkIntervalRepository {

  List<WorkInterval> findWorkIntervals(long specialistId);
}
