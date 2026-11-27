package com.devmind.ai.repository;

import java.util.List;

public record ExtractedRepository(List<ExtractedFile> files, int javaFileCount) {
}
