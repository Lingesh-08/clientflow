package com.clientflow.audit;

import com.clientflow.tenancy.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class AuditService {
    private final JdbcTemplate jdbc;

    AuditService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** MANDATORY: the change and its audit row commit or roll back together. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(String action, UUID target, String detail) {
        var s = TenantContext.current();
        jdbc.update("INSERT INTO clientflow.audit_logs (tenant_id, actor_id, action, target_id, detail) VALUES (?, ?, ?, ?, ?)",
                s.tenantId(), s.userId(), action, target, detail);
    }
}
