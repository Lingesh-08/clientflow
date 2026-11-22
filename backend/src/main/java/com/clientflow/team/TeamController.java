package com.clientflow.team;

import com.clientflow.audit.AuditService;
import com.clientflow.tenancy.TenantContext;
import com.clientflow.web.ApiException;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/users")
@PreAuthorize("hasRole('ADMIN')")
class TeamController {
    record View(UUID id, String name, String email, Role role, UUID clientId, boolean active) {
        static View of(AppUser u) {
            return new View(u.getId(), u.getName(), u.getEmail(), u.getRole(), u.getClientId(), u.isActive());
        }
    }

    private final UserRepository users;
    private final AuditService audit;

    TeamController(UserRepository users, AuditService audit) {
        this.users = users;
        this.audit = audit;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public List<View> list() {
        return users.findAll(Sort.by("name")).stream().map(View::of).toList();
    }

    @PostMapping("/{id}/deactivate")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void deactivate(@PathVariable UUID id) {
        if (id.equals(TenantContext.current().userId())) throw ApiException.badRequest("You cannot deactivate yourself");
        var u = users.findById(id).orElseThrow(ApiException::notFound);
        u.deactivate();
        users.flush();
        audit.record("USER_DEACTIVATED", id, u.getName());
    }
}
