package com.devmind.ai.documents;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

@Component
public class IngestionRecovery implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(IngestionRecovery.class);

    private final DocumentRepository documentRepository;
    private final IngestionService ingestionService;

    public IngestionRecovery(DocumentRepository documentRepository, IngestionService ingestionService) {
        this.documentRepository = documentRepository;
        this.ingestionService = ingestionService;
    }

    @Override
    public void run(ApplicationArguments args) {
        for (Document document : documentRepository.findByStatus(Document.Status.PROCESSING)) {
            log.info("Recovering pending ingestion for document {}", document.getId());
            try {
                ingestionService.processAsync(document.getId());
            } catch (RuntimeException ex) {
                log.error("Could not queue recovered ingestion for document {} ({})",
                        document.getId(), ex.getClass().getSimpleName());
            }
        }
    }
}
