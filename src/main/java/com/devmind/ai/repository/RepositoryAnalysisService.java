package com.devmind.ai.repository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class RepositoryAnalysisService {
    private static final Logger log = LoggerFactory.getLogger(RepositoryAnalysisService.class);

    private final RepositoryProjectRepository projectRepository;
    private final RepositoryFileJdbcRepository fileRepository;
    private final GraphJdbcRepository graphRepository;
    private final JavaGraphAnalyzer analyzer;
    private final TransactionTemplate transactionTemplate;

    public RepositoryAnalysisService(RepositoryProjectRepository projectRepository,
                                     RepositoryFileJdbcRepository fileRepository,
                                     GraphJdbcRepository graphRepository,
                                     JavaGraphAnalyzer analyzer,
                                     TransactionTemplate transactionTemplate) {
        this.projectRepository = projectRepository;
        this.fileRepository = fileRepository;
        this.graphRepository = graphRepository;
        this.analyzer = analyzer;
        this.transactionTemplate = transactionTemplate;
    }

    @Async("repositoryAnalysisExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onRepositoryUploaded(RepositoryUploadedEvent event) {
        analyze(event.projectId());
    }

    @Async("repositoryAnalysisExecutor")
    public void processAsync(UUID projectId) {
        analyze(projectId);
    }

    void analyze(UUID projectId) {
        RepositoryProject project = projectRepository.findById(projectId).orElse(null);
        if (project == null || project.getStatus() != RepositoryProject.Status.PROCESSING) {
            return;
        }
        try {
            List<StoredRepositoryFile> files = fileRepository.findAll(projectId);
            if (files.isEmpty()) {
                throw new RepositoryAnalysisException("NO_SOURCE_FILES", "Repository has no stored source files");
            }
            GraphAnalysis analysis = analyzer.analyze(files);
            transactionTemplate.executeWithoutResult(status -> {
                Map<String, UUID> fileIds = fileRepository.fileIds(projectId);
                graphRepository.replaceGraph(projectId, analysis, fileIds);
                int updated = projectRepository.markReady(
                        projectId,
                        RepositoryProject.Status.PROCESSING,
                        RepositoryProject.Status.READY,
                        analysis.nodes().size(),
                        analysis.edges().size()
                );
                if (updated == 0) {
                    throw new RepositoryAnalysisException("ANALYSIS_STALE",
                            "Repository analysis result is no longer current");
                }
            });
            log.info("Repository {} analyzed: {} nodes, {} edges",
                    projectId, analysis.nodes().size(), analysis.edges().size());
        } catch (Exception ex) {
            String code = ex instanceof RepositoryAnalysisException analysisException
                    ? analysisException.getCode()
                    : "ANALYSIS_FAILED";
            log.error("Repository {} analysis failed ({})", projectId, code);
            markFailed(projectId, code);
        }
    }

    private void markFailed(UUID projectId, String code) {
        try {
            transactionTemplate.executeWithoutResult(status -> {
                graphRepository.deleteGraph(projectId);
                projectRepository.transitionStatus(
                        projectId,
                        RepositoryProject.Status.PROCESSING,
                        RepositoryProject.Status.FAILED,
                        code
                );
            });
        } catch (RuntimeException cleanupFailure) {
            log.error("Repository {} failure state could not be recorded", projectId);
        }
    }
}
