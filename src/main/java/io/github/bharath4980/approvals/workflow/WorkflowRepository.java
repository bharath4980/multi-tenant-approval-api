package io.github.bharath4980.approvals.workflow;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WorkflowRepository extends JpaRepository<Workflow, UUID> {

    @EntityGraph(attributePaths = "steps")
    Optional<Workflow> findWithStepsById(UUID id);

    @EntityGraph(attributePaths = "steps")
    List<Workflow> findAllByOrderByCreatedAtAsc();

    boolean existsByName(String name);
}
