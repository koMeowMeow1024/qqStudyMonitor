package com.komeowmeow.qqstudymonitor.infrastructure.persistence;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public class MemberStatusRepository {
    private final JdbcTemplate jdbc;

    public MemberStatusRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void ensurePendingForAllMembers(long assignmentId, long groupId, List<GroupMemberRepository.MemberRow> members) {
        for (GroupMemberRepository.MemberRow member : members) {
            jdbc.update("""
                    INSERT INTO assignment_member_status
                        (assignment_id, group_id, user_id, user_name, status, updated_at)
                    VALUES (?, ?, ?, ?, 'pending', CURRENT_TIMESTAMP)
                    ON CONFLICT(assignment_id, user_id) DO NOTHING
                    """, assignmentId, groupId, member.userId(), member.userName());
        }
    }

    public void markPending(long assignmentId, long groupId, long userId, String userName) {
        writeStatus(assignmentId, groupId, userId, userName, "pending");
    }

    public void markSubmitted(long assignmentId, long groupId, long userId, String userName) {
        writeStatus(assignmentId, groupId, userId, userName, "submitted");
    }

    private void writeStatus(long assignmentId, long groupId, long userId, String userName, String status) {
        jdbc.update("""
                INSERT INTO assignment_member_status
                    (assignment_id, group_id, user_id, user_name, status, updated_at)
                VALUES (?, ?, ?, ?, ?, CURRENT_TIMESTAMP)
                ON CONFLICT(assignment_id, user_id) DO UPDATE SET
                    status = excluded.status,
                    user_name = excluded.user_name,
                    updated_at = CURRENT_TIMESTAMP
                """, assignmentId, groupId, userId, userName == null ? "" : userName, status);
    }

    public boolean isSubmitted(long assignmentId, long userId) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM assignment_member_status
                WHERE assignment_id = ? AND user_id = ? AND status = 'submitted'
                """, Integer.class, assignmentId, userId);
        return count != null && count > 0;
    }

    public List<PendingMemberRow> listPending(long assignmentId) {
        return jdbc.query("""
                SELECT user_id, user_name FROM assignment_member_status
                WHERE assignment_id = ? AND status = 'pending'
                ORDER BY user_name, user_id
                """, (rs, rowNum) -> new PendingMemberRow(rs.getLong("user_id"), rs.getString("user_name")), assignmentId);
    }

    /** 只取还没被定向提醒过的人，保证每人对每项作业最多收到一次。 */
    public List<PendingMemberRow> listPendingWithoutReminder(long assignmentId) {
        return jdbc.query("""
                SELECT user_id, user_name FROM assignment_member_status
                WHERE assignment_id = ? AND status = 'pending' AND reminder_sent = 0
                ORDER BY user_id
                """, (rs, rowNum) -> new PendingMemberRow(rs.getLong("user_id"), rs.getString("user_name")), assignmentId);
    }

    public void markReminderSent(long assignmentId, long userId) {
        jdbc.update("""
                UPDATE assignment_member_status SET reminder_sent = 1
                WHERE assignment_id = ? AND user_id = ?
                """, assignmentId, userId);
    }

    public int countMembers(long assignmentId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM assignment_member_status WHERE assignment_id = ?",
                Integer.class, assignmentId);
        return count == null ? 0 : count;
    }

    public List<UserAssignmentStatusRow> listPendingForUser(long userId) {
        return jdbc.query("""
                SELECT a.id, a.group_id, a.title, a.due_at, s.status
                FROM assignment a
                JOIN assignment_member_status s ON s.assignment_id = a.id AND s.user_id = ?
                WHERE a.status = 'published' AND s.status = 'pending'
                ORDER BY a.group_id, a.id DESC
                """, (rs, rowNum) -> new UserAssignmentStatusRow(
                rs.getLong("id"),
                rs.getLong("group_id"),
                rs.getString("title"),
                rs.getString("due_at"),
                rs.getString("status")), userId);
    }

    public record PendingMemberRow(long userId, String userName) {
    }

    public record UserAssignmentStatusRow(long assignmentId, long groupId, String title, String dueAt, String status) {
    }
}
