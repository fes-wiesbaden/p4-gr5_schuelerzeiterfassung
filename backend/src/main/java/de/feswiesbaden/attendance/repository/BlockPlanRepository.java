package de.feswiesbaden.attendance.repository;

import de.feswiesbaden.attendance.entities.BlockAssignment;
import de.feswiesbaden.attendance.entities.BlockPlan;
import jakarta.persistence.EntityManager;
import java.time.LocalDate;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Speichert und liest Blockpläne und ihre Blockzeiträume (Blockzuordnungen) */
@Repository
public class BlockPlanRepository {
  private final EntityManager entityManager;

  private final JdbcTemplate jdbc;

  public BlockPlanRepository(EntityManager entityManager, JdbcTemplate jdbc) {
    this.entityManager = entityManager;
    this.jdbc = jdbc;
  }

  /** Fügt den Blockplan in den aktuellen Persistenzkontext ein */
  public void insert(BlockPlan plan) {
    entityManager.persist(plan);
  }

  /** Lädt Beginn und Ende des Blockplans mit Lesesperre */
  public Optional<PlanDates> lockPlanDates(Long planId) {
    return jdbc
        .query(
            "SELECT starts_on, ends_on FROM block_plan WHERE id = ? FOR SHARE",
            (row, index) ->
                new PlanDates(
                    row.getDate("starts_on").toLocalDate(), row.getDate("ends_on").toLocalDate()),
            planId)
        .stream()
        .findFirst();
  }

  /** Prüft, ob der Blockplan Blöcke enthält, deren Enddatum am angegebenen Tag oder danach liegt */
  public boolean hasUnfinishedBlocks(Long planId, LocalDate today) {
    return !jdbc.queryForList(
            "SELECT id FROM block_assignment WHERE block_plan_id = ? AND ends_on >= ? FOR UPDATE",
            Long.class,
            planId,
            today)
        .isEmpty();
  }

  /** Prüft, ob der Blockplan bereits einen zeitlich überlappenden Blockzeitraum enthält */
  public boolean hasOverlappingBlockAssignment(
      Long blockPlanId, LocalDate startsOn, LocalDate endsOn) {
    return !jdbc.queryForList(
            "SELECT id FROM block_assignment WHERE block_plan_id = ?"
                + " AND starts_on <= ? AND ends_on >= ?",
            Long.class,
            blockPlanId,
            endsOn,
            startsOn)
        .isEmpty();
  }

  /** Legt einen Blockzeitraum im Blockplan an und liefert dessen erzeugte ID */
  public Long insertBlockAssignment(Long blockPlanId, LocalDate startsOn, LocalDate endsOn) {
    BlockAssignment assignment = new BlockAssignment();
    assignment.setBlockPlan(entityManager.getReference(BlockPlan.class, blockPlanId));
    assignment.setStartsOn(startsOn);
    assignment.setEndsOn(endsOn);
    entityManager.persist(assignment);
    return assignment.getId();
  }

  /** Sperrt den Blockzeitraum und liefert seinen Blockplan sowie Beginn und Ende */
  public Optional<BlockPeriod> lockBlockAssignment(Long blockAssignmentId) {
    return jdbc
        .query(
            "SELECT block_plan_id, starts_on, ends_on FROM block_assignment WHERE id = ? FOR UPDATE",
            (row, index) ->
                new BlockPeriod(
                    row.getLong("block_plan_id"),
                    row.getDate("starts_on").toLocalDate(),
                    row.getDate("ends_on").toLocalDate()),
            blockAssignmentId)
        .stream()
        .findFirst();
  }

  /** Enthält Beginn und Ende eines Blockplans */
  public record PlanDates(LocalDate startsOn, LocalDate endsOn) {}

  /** Enthält den Blockplan sowie Beginn und Ende eines Blockzeitraums */
  public record BlockPeriod(Long blockPlanId, LocalDate startsOn, LocalDate endsOn) {}
}
