package io.github.bharath4980.approvals.request;

import io.github.bharath4980.approvals.audit.AuditAction;
import io.github.bharath4980.approvals.audit.AuditEvent;
import io.github.bharath4980.approvals.auth.CurrentUser;
import io.github.bharath4980.approvals.common.PageResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/requests")
public class ApprovalRequestController {

    public static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
    public static final String REPLAYED_HEADER = "Idempotent-Replayed";

    private final ApprovalRequestService service;

    public ApprovalRequestController(ApprovalRequestService service) {
        this.service = service;
    }

    /** A replayed call returns the same 201 and body as the original, plus Idempotent-Replayed: true. */
    @PostMapping
    public ResponseEntity<RequestResponse> create(@AuthenticationPrincipal Jwt jwt,
                                                  @RequestHeader(IDEMPOTENCY_KEY_HEADER) String idempotencyKey,
                                                  @Valid @RequestBody CreateApprovalRequest body) {
        ApprovalRequestService.CreateResult result = service.create(CurrentUser.from(jwt), idempotencyKey,
                new ApprovalRequestService.NewRequest(body.workflowId(), body.title(), body.description(),
                        body.amount(), body.currency()));
        return ResponseEntity.created(URI.create("/api/requests/" + result.request().id()))
                .header(REPLAYED_HEADER, Boolean.toString(result.replayed()))
                .body(result.request());
    }

    @GetMapping
    public PageResponse<RequestResponse> list(@AuthenticationPrincipal Jwt jwt,
                                              @RequestParam(defaultValue = "mine") String view,
                                              @RequestParam(defaultValue = "0") int page,
                                              @RequestParam(defaultValue = "20") int size) {
        return service.list(CurrentUser.from(jwt), view, page, size);
    }

    @GetMapping("/{id}")
    public RequestResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return service.get(CurrentUser.from(jwt), id);
    }

    @PostMapping("/{id}/approve")
    public RequestResponse approve(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                   @Valid @RequestBody DecisionRequest body) {
        return service.approve(CurrentUser.from(jwt), id, body.version(), body.comment());
    }

    @PostMapping("/{id}/reject")
    public RequestResponse reject(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                  @Valid @RequestBody DecisionRequest body) {
        return service.reject(CurrentUser.from(jwt), id, body.version(), body.comment());
    }

    @PostMapping("/{id}/cancel")
    public RequestResponse cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                  @Valid @RequestBody DecisionRequest body) {
        return service.cancel(CurrentUser.from(jwt), id, body.version(), body.comment());
    }

    @GetMapping("/{id}/audit")
    public List<AuditEventResponse> audit(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return service.history(CurrentUser.from(jwt), id).stream().map(AuditEventResponse::from).toList();
    }

    public record CreateApprovalRequest(
            @NotNull UUID workflowId,
            @NotBlank @Size(max = 200) String title,
            @Size(max = 2000) String description,
            @NotNull @DecimalMin(value = "0.01") @Digits(integer = 12, fraction = 2) BigDecimal amount,
            @NotBlank @Pattern(regexp = "^[A-Za-z]{3}$", message = "must be a 3-letter currency code") String currency) {
    }

    /** {@code version} is the request version the client last read (optimistic locking). */
    public record DecisionRequest(@NotNull @PositiveOrZero Long version, @Size(max = 1000) String comment) {
    }

    public record AuditEventResponse(long id, UUID actorId, AuditAction action, RequestStatus fromStatus,
                                     RequestStatus toStatus, Integer stepOrder, String comment, Instant createdAt) {
        static AuditEventResponse from(AuditEvent e) {
            return new AuditEventResponse(e.getId(), e.getActorId(), e.getAction(), e.getFromStatus(), e.getToStatus(),
                    e.getStepOrder(), e.getComment(), e.getCreatedAt());
        }
    }
}
