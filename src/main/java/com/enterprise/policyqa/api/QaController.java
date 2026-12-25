package com.enterprise.policyqa.api;

import com.enterprise.policyqa.api.dto.QaAnswerResponse;
import com.enterprise.policyqa.api.dto.ChatModelOptionsResponse;
import com.enterprise.policyqa.api.dto.QaAskRequest;
import com.enterprise.policyqa.retrieval.PolicyQaService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/qa")
public class QaController {

    private final PolicyQaService qaService;

    public QaController(PolicyQaService qaService) {
        this.qaService = qaService;
    }

    @GetMapping("/models")
    public ChatModelOptionsResponse models() {
        return new ChatModelOptionsResponse(qaService.defaultChatModel(), qaService.availableChatModels());
    }

    @PostMapping("/ask")
    public QaAnswerResponse ask(
            @Valid @RequestBody QaAskRequest request,
            HttpServletRequest servletRequest
    ) {
        // Never trust a caller-supplied identity header for rate limiting.
        // In production, Spring Security supplies the subject from a validated JWT/OIDC principal.
        String callerId = servletRequest.getUserPrincipal() == null
            ? servletRequest.getRemoteAddr()
            : servletRequest.getUserPrincipal().getName();
        return qaService.ask(request, callerId);
    }
}
