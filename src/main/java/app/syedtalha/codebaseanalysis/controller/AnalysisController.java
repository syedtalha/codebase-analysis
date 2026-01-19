package app.syedtalha.codebaseanalysis.controller;

import app.syedtalha.codebaseanalysis.model.CodebaseAnalysis;
import app.syedtalha.codebaseanalysis.service.AnalysisOrchestrator;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.file.Paths;

@RestController
@RequestMapping("/api/analysis")
public class AnalysisController {

    private final AnalysisOrchestrator orchestrator;

    public AnalysisController(AnalysisOrchestrator orchestrator) {
        this.orchestrator = orchestrator;
    }

    @PostMapping
    public CodebaseAnalysis analyze(@RequestParam String path) {
        return orchestrator.orchestrate(Paths.get(path));
    }
}
