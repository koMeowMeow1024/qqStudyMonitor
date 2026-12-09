package com.komeowmeow.qqstudymonitor.scheduler;

import com.komeowmeow.qqstudymonitor.adapter.qq.QqClient;
import com.komeowmeow.qqstudymonitor.application.MemberNotifier;
import com.komeowmeow.qqstudymonitor.config.StudyMonitorProperties;
import com.komeowmeow.qqstudymonitor.infrastructure.persistence.AssignmentRepository;
import com.komeowmeow.qqstudymonitor.infrastructure.persistence.MemberStatusRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

@Component
public class AssignmentReminderScheduler {
    private static final Logger log = LoggerFactory.getLogger(AssignmentReminderScheduler.class);

    private final AssignmentRepository assignmentRepository;
    private final MemberStatusRepository memberStatusRepository;
    private final StudyMonitorProperties properties;
    private final QqClient qqClient;
    private final MemberNotifier memberNotifier;

    public AssignmentReminderScheduler(
            AssignmentRepository assignmentRepository,
            MemberStatusRepository memberStatusRepository,
            StudyMonitorProperties properties,
            QqClient qqClient,
            MemberNotifier memberNotifier) {
        this.assignmentRepository = assignmentRepository;
        this.memberStatusRepository = memberStatusRepository;
        this.properties = properties;
        this.qqClient = qqClient;
        this.memberNotifier = memberNotifier;
    }

    /**
     * 群里只报人数，名字只发给本人。
     *
     * <p>原来的写法是把未交名单整条发到群里，等于在全班面前点名；
     * 这与「不给个人维度统计」的边界相冲突，所以现在拆成两条路：
     * 群消息只给计数，提醒单独私聊到本人，且每人对每项作业只提醒一次。
     */
    @Scheduled(fixedDelay = 60_000, initialDelay = 30_000)
    public void remindDueAssignments() {
        LocalDateTime now = LocalDateTime.now();
        var dueRows = assignmentRepository.findDueForReminder(now, properties.getReminderLeadMinutes());
        for (AssignmentRepository.AssignmentRow assignment : dueRows) {
            if (!properties.isMonitoredGroup(assignment.groupId())) {
                continue;
            }
            var pending = memberStatusRepository.listPending(assignment.id());
            if (pending.isEmpty()) {
                assignmentRepository.markReminded(assignment.id());
                continue;
            }

            // 先发本人提醒：送达才标记，失败留给下一分钟重试，不会重复打扰已提醒的人。
            int notified = 0;
            for (var row : memberStatusRepository.listPendingWithoutReminder(assignment.id())) {
                if (memberNotifier.notify(row.userId(), privateReminderText(assignment))) {
                    memberStatusRepository.markReminderSent(assignment.id(), row.userId());
                    notified++;
                }
            }

            String text = "【截止提醒】《" + assignment.title() + "》"
                    + (assignment.dueAt() == null || assignment.dueAt().isBlank() ? "" : " 截止 " + assignment.dueAt())
                    + "，还有 " + pending.size() + " 人未交，我已单独提醒本人。";
            try {
                qqClient.sendGroupMessage(assignment.groupId(), text).join();
                assignmentRepository.markReminded(assignment.id());
                log.info("已提醒群 {} 作业 {}，定向提醒 {} 人", assignment.groupId(), assignment.title(), notified);
            } catch (Exception error) {
                log.warn("发送截止提醒失败，assignment={}", assignment.id(), error);
            }
        }
    }

    private static String privateReminderText(AssignmentRepository.AssignmentRow assignment) {
        String due = assignment.dueAt() == null || assignment.dueAt().isBlank() ? "" : "，截止 " + assignment.dueAt();
        return "【截止提醒】《" + assignment.title() + "》" + due + "，记录里你还没交。\n"
                + "交完不用回我，老师发已交名册后我会自动对上。";
    }
}
