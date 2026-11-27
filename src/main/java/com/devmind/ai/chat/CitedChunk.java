package com.devmind.ai.chat;

import com.devmind.ai.retrieval.RetrievedChunk;

public record CitedChunk(int citation, RetrievedChunk chunk) {
}
