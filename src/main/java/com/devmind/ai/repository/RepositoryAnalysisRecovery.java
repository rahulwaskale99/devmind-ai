package com.devmind.ai.repository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

@Component
public class RepositoryAnalysisRecovery implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(RepositoryAnalysisRecovery.class);

    private final RepositoryProjectRepository projectRepository;
    private final RepositoryAnalysisService analysisService;

    public RepositoryAnalysisRecovery(RepositoryProjectRepository projectRepository,
                                      RepositoryAnalysisService analysisService) {
        this.projectRepository = projectRepository;
        this.analysisService = analysisService;
    }

    @Override
    public void run(ApplicationArguments args) {
        for (RepositoryProject project : projectRepository.findByStatus(RepositoryProject.Status.PROCESSING)) {
            log.info("Resuming repository analysis {}", project.getId());
            analysisService.processAsync(project.getId());
        }
    }
}
