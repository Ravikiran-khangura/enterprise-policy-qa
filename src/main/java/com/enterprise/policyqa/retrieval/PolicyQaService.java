package com.enterprise.policyqa.retrieval;

import java.util.List;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import java.net.SocketTimeoutException;
import java.io.InterruptedIOException;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.advisor.RetrievalAugmentationAdvisor;
import org.springframework.ai.rag.generation.augmentation.ContextualQueryAugmenter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import com.enterprise.policyqa.api.dto.AnswerStatus;
import com.enterprise.policyqa.api.dto.PolicyCitation;
import com.enterprise.policyqa.api.dto.QaAnswerResponse;
import com.enterprise.policyqa.api.dto.QaAskRequest;
import com.enterprise.policyqa.cache.CorpusEpochService;
import com.enterprise.policyqa.cache.PolicyCacheService;
import com.enterprise.policyqa.cache.RedisRateLimiterService;
import com.enterprise.policyqa.domain.RetrievedChunk;
import com.enterprise.policyqa.ingestion.HashingUtils;
import com.enterprise.policyqa.observability.PolicyQaMetrics;

@Service
public class PolicyQaService {

    private static final PromptTemplate CONTEXT_TEMPLATE = new PromptTemplate("""
            <policy_context>
            {context}
            </policy_context>

            <user_question>
            {query}
            </user_question>

            Return a JSON object with fields: status ("ANSWERED" | "NO_COVERAGE" | "CONFLICTING_POLICIES"), answer, and citations.
            """);

    private final ChatClient chatClient;
    private final HybridPolicyDocumentRetriever retriever;
    private final CitationVerifier citationVerifier;
    private final PolicyCacheService cacheService;
    private final CorpusEpochService epochService;
    private final RedisRateLimiterService rateLimiter;
    private final PolicyQaMetrics metrics;
        private final String activeChatModel;
        private final List<String> availableChatModels;
        private ChatClient openAiAlternateChatClient;

    public PolicyQaService(
            ChatClient policyQaChatClient,
            HybridPolicyDocumentRetriever retriever,
            CitationVerifier citationVerifier,
            PolicyCacheService cacheService,
            CorpusEpochService epochService,
            RedisRateLimiterService rateLimiter,
            PolicyQaMetrics metrics,
            @Value("${policyqa.chat.default-model:${spring.ai.google.genai.chat.model:${spring.ai.openai.chat.model:gemini-3.8-flash}}}")
            String activeChatModel,
            @Value("${policyqa.chat.available-models:}") String configuredChatModels
    ) {
        this.chatClient = policyQaChatClient;
        this.retriever = retriever;
        this.citationVerifier = citationVerifier;
        this.cacheService = cacheService;
        this.epochService = epochService;
        this.rateLimiter = rateLimiter;
        this.metrics = metrics;
        this.activeChatModel = activeChatModel;
                Set<String> models = new LinkedHashSet<>();
                models.add(activeChatModel);
                for (String configuredModel : configuredChatModels.split(",")) {
                        String model = configuredModel.trim();
                        if (!model.isEmpty()) {
                                models.add(model);
                        }
                }
                this.availableChatModels = List.copyOf(models);
    }

        @Autowired(required = false)
        public void setOpenAiAlternateChatClient(
                        @Qualifier("openAiAlternateChatClient") ChatClient openAiAlternateChatClient
        ) {
                this.openAiAlternateChatClient = openAiAlternateChatClient;
        }

        public List<String> availableChatModels() {
                return availableChatModels;
        }

        public String defaultChatModel() {
                return activeChatModel;
        }

    public QaAnswerResponse ask(QaAskRequest request, String callerId) {
        long startNs = System.nanoTime();
        String requestId = "req_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);

        if (!rateLimiter.allow(callerId)) {
            throw new RateLimitExceededException("Rate limit exceeded. Please retry shortly.");
        }

        String selectedModel = request.model() == null || request.model().isBlank()
                ? activeChatModel
                : request.model().trim();
                if (!availableChatModels.contains(selectedModel)) {
            throw new IllegalArgumentException("Unsupported chat model. Choose one of: "
                    + String.join(", ", availableChatModels));
        }

                ChatClient selectedChatClient = chatClient;
                String providerModel = selectedModel;
                if (selectedModel.startsWith("openai:")) {
                        if (openAiAlternateChatClient == null) {
                                throw new IllegalStateException("OpenAI chat is not configured. Start with the multi-provider profile and set OPENAI_COMPAT_API_KEY.");
                        }
                        selectedChatClient = openAiAlternateChatClient;
                        providerModel = selectedModel.substring("openai:".length());
                }
                else if (selectedModel.startsWith("gemini:")) {
                        providerModel = selectedModel.substring("gemini:".length());
                }

        long epoch = epochService.currentEpoch();
        String normalizedQuery = HashingUtils.normalizeQuery(request.question());
        String cacheKey = cacheService.responseKey(
                epoch, normalizedQuery, request.department(), request.asOfDate(), selectedModel
        );

        var cached = cacheService.getCachedAnswer(cacheKey);
        if (cached.isPresent()) {
            QaAnswerResponse hit = cached.get();
            long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
            metrics.recordQaRequest(hit.status().name(), true, request.department());
            metrics.recordQaStageLatency("total", elapsedMs);
            return new QaAnswerResponse(
                    requestId,
                    hit.status(),
                    hit.answer(),
                    hit.citations(),
                    new QaAnswerResponse.Meta(true, epoch, hit.meta().model(), elapsedMs)
            );
        }

        long retrieveStart = System.nanoTime();
        List<RetrievedChunk> chunks = retriever.retrieveChunks(
                request.question(), request.department(), request.asOfDate()
        );
        metrics.recordQaStageLatency("db_hybrid", (System.nanoTime() - retrieveStart) / 1_000_000L);

        if (chunks.isEmpty()) {
            long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
            QaAnswerResponse noCoverage = new QaAnswerResponse(
                    requestId,
                    AnswerStatus.NO_COVERAGE,
                    "No active policy excerpts covered this question. Please verify with HR or Compliance.",
                    List.of(),
                    new QaAnswerResponse.Meta(false, epoch, selectedModel, elapsedMs)
            );
            cacheService.putCachedAnswer(cacheKey, noCoverage);
            metrics.recordQaRequest(AnswerStatus.NO_COVERAGE.name(), false, request.department());
            metrics.recordQaStageLatency("total", elapsedMs);
            return noCoverage;
        }

        List<Document> documents = chunks.stream()
                .map(HybridPolicyDocumentRetriever::toDocument)
                .toList();

        // Reuse the pre-fetched chunks inside Spring AI's modular RetrievalAugmentationAdvisor
        // so we avoid a duplicate DB round-trip and can strictly verify returned chunk IDs.
        RetrievalAugmentationAdvisor ragAdvisor = RetrievalAugmentationAdvisor.builder()
                .documentRetriever(query -> documents)
                .queryAugmenter(ContextualQueryAugmenter.builder()
                        .promptTemplate(CONTEXT_TEMPLATE)
                        .allowEmptyContext(false)
                        .build())
                .build();

        long llmStart = System.nanoTime();
                ModelQaPayload payload;
                try {
                        payload = selectedChatClient.prompt()
                                        .options(ChatOptions.builder().model(providerModel))
                                        .user(request.question())
                                        .advisors(ragAdvisor)
                                        .call()
                                        .entity(ModelQaPayload.class);
                }
                catch (RuntimeException ex) {
                        if (hasTimeoutCause(ex)) {
                                throw new AiProviderTimeoutException("The selected AI provider did not respond in time. Please retry or choose another model.", ex);
                        }
                        com.google.genai.errors.ApiException googleException = findCause(ex, com.google.genai.errors.ApiException.class);
                        if (googleException != null && googleException.code() == 429) {
                                throw new AiProviderQuotaException("The Gemini API is busy or has reached its quota. Wait briefly or choose another model.", ex);
                        }
                        if (googleException != null && googleException.code() >= 500) {
                                throw new AiProviderUnavailableException("The Gemini API is temporarily unavailable. Please retry or choose another model.", ex);
                        }
                        if (googleException != null && googleException.code() == 404) {
                                throw new AiProviderModelException("The selected Gemini model is unavailable. Choose a currently supported model.", ex);
                        }
                        throw ex;
                }
        metrics.recordQaStageLatency("llm", (System.nanoTime() - llmStart) / 1_000_000L);

        AnswerStatus status = (payload != null && payload.status() != null)
                ? payload.status()
                : AnswerStatus.NO_COVERAGE;
        String answerText = (payload != null && payload.answer() != null)
                ? payload.answer()
                : "No policy answer could be generated.";

        CitationVerifier.VerificationResult verification = citationVerifier.verify(
                payload == null ? List.of() : payload.citations(),
                chunks
        );
        metrics.recordStrippedCitations(verification.strippedCount());

        if (status == AnswerStatus.ANSWERED && verification.citations().isEmpty()) {
            // Downgrade if every citation failed grounding verification.
            status = AnswerStatus.NO_COVERAGE;
            answerText = "No verified policy citations supported an answer to this question.";
        }

        long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
        QaAnswerResponse response = new QaAnswerResponse(
                requestId,
                status,
                answerText,
                verification.citations(),
                new QaAnswerResponse.Meta(false, epoch, selectedModel, elapsedMs)
        );
        cacheService.putCachedAnswer(cacheKey, response);
        metrics.recordQaRequest(status.name(), false, request.department());
        metrics.recordQaStageLatency("total", elapsedMs);
        return response;
    }

        private static boolean hasTimeoutCause(Throwable error) {
                for (Throwable cause = error; cause != null; cause = cause.getCause()) {
                        if (cause instanceof SocketTimeoutException || cause instanceof InterruptedIOException) {
                                return true;
                        }
                }
                return false;
        }

        private static <T extends Throwable> T findCause(Throwable error, Class<T> type) {
                for (Throwable cause = error; cause != null; cause = cause.getCause()) {
                        if (type.isInstance(cause)) {
                                return type.cast(cause);
                        }
                }
                return null;
        }

    public record ModelQaPayload(
            AnswerStatus status,
            String answer,
            List<PolicyCitation> citations
    ) {}

    public static class RateLimitExceededException extends RuntimeException {
        public RateLimitExceededException(String message) {
            super(message);
        }
    }

        public static class AiProviderTimeoutException extends RuntimeException {
                public AiProviderTimeoutException(String message, Throwable cause) {
                        super(message, cause);
                }
        }

        public static class AiProviderUnavailableException extends RuntimeException {
                public AiProviderUnavailableException(String message, Throwable cause) {
                        super(message, cause);
                }
        }

        public static class AiProviderQuotaException extends RuntimeException {
                public AiProviderQuotaException(String message, Throwable cause) {
                        super(message, cause);
                }
        }

        public static class AiProviderModelException extends RuntimeException {
                public AiProviderModelException(String message, Throwable cause) {
                        super(message, cause);
                }
        }
}
