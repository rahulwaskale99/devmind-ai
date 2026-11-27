package com.devmind.ai.repository;

import java.util.List;

public record AffectedTestsResponse(int count, List<AffectedTest> tests) {
}
