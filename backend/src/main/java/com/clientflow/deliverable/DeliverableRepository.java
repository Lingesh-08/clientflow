package com.clientflow.deliverable;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

interface DeliverableRepository extends JpaRepository<Deliverable, UUID> {
}
