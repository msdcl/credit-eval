package com.crediteval.agent.controller;

import com.crediteval.agent.model.LoanApplication;
import com.crediteval.agent.model.UnderwriteDecision;
import com.crediteval.agent.service.UnderwriteService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class UnderwriteController {

    private final UnderwriteService service;

    public UnderwriteController(UnderwriteService service) {
        this.service = service;
    }

    @PostMapping("/underwrite")
    public ResponseEntity<UnderwriteDecision> underwrite(@Valid @RequestBody LoanApplication application) {
        UnderwriteDecision decision = service.underwrite(application);
        return ResponseEntity.ok(decision);
    }
}
