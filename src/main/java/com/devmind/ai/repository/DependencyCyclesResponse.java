package com.devmind.ai.repository;

import java.util.List;

public record DependencyCyclesResponse(
        int count,
        List<DependencyCycle> cycles
) {
}
