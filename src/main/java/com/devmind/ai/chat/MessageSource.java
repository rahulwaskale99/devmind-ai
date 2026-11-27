package com.devmind.ai.chat;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.util.UUID;

@Entity
@Table(name = "message_sources")
public class MessageSource {
    @Id
    private UUID id;

    @Column(name = "message_id", nullable = false)
    private UUID messageId;

    @Column(nullable = false)
    private int citation;

    @Column(name = "document_id", nullable = false)
    private UUID documentId;

    @Column(name = "chunk_id", nullable = false)
    private UUID chunkId;

    @Column(nullable = false, length = 255)
    private String filename;

    @Column(length = 500)
    private String heading;

    @Column(name = "chunk_index", nullable = false)
    private int chunkIndex;

    @Column(nullable = false)
    private double score;

    @Column(nullable = false, columnDefinition = "text")
    private String excerpt;

    protected MessageSource() {
    }

    public MessageSource(UUID messageId, int citation, UUID documentId, UUID chunkId,
                         String filename, String heading, int chunkIndex, double score, String excerpt) {
        this.messageId = messageId;
        this.citation = citation;
        this.documentId = documentId;
        this.chunkId = chunkId;
        this.filename = filename;
        this.heading = heading;
        this.chunkIndex = chunkIndex;
        this.score = score;
        this.excerpt = excerpt;
    }

    @PrePersist
    void prePersist() {
        if (id == null) {
            id = UUID.randomUUID();
        }
    }

    public UUID getMessageId() {
        return messageId;
    }

    public int getCitation() {
        return citation;
    }

    public UUID getDocumentId() {
        return documentId;
    }

    public UUID getChunkId() {
        return chunkId;
    }

    public String getFilename() {
        return filename;
    }

    public String getHeading() {
        return heading;
    }

    public int getChunkIndex() {
        return chunkIndex;
    }

    public double getScore() {
        return score;
    }

    public String getExcerpt() {
        return excerpt;
    }
}
