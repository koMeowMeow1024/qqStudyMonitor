package com.komeowmeow.qqstudymonitor.application;

import com.komeowmeow.qqstudymonitor.infrastructure.persistence.AssignmentDraftRepository;
import com.komeowmeow.qqstudymonitor.infrastructure.persistence.AssignmentRepository;
import com.komeowmeow.qqstudymonitor.infrastructure.persistence.AssignmentRepository.AssignmentRow;
import com.komeowmeow.qqstudymonitor.infrastructure.persistence.CourseMaterialRepository;
import com.komeowmeow.qqstudymonitor.infrastructure.persistence.GroupMemberRepository;
import com.komeowmeow.qqstudymonitor.infrastructure.persistence.MemberStatusRepository;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.stream.Collectors;

@Service
public class GroupClassAffairsService {
    private final RoleGuard roleGuard;
    private final StudyAiService studyAiService;
    private final AssignmentDraftRepository draftRepository;
    private final AssignmentRepository assignmentRepository;
    private final MemberStatusRepository memberStatusRepository;
    private final GroupMemberRepository groupMemberRepository;
    private final CourseMaterialRepository courseMaterialRepository;
    private final GroupRosterSyncService groupRosterSyncService;
    private final SubmissionRosterService submissionRosterService;
    private final SyllabusService syllabusService;
    private final CourseNavigationService courseNavigationService;
    private final WebSearchService webSearchService;
    private final WrongQuestionService wrongQuestionService;
    private final MemberNotifier memberNotifier;

    public GroupClassAffairsService(
            RoleGuard roleGuard,
            StudyAiService studyAiService,
            AssignmentDraftRepository draftRepository,
            AssignmentRepository assignmentRepository,
            MemberStatusRepository memberStatusRepository,
            GroupMemberRepository groupMemberRepository,
            CourseMaterialRepository courseMaterialRepository,
            GroupRosterSyncService groupRosterSyncService,
            SubmissionRosterService submissionRosterService,
            SyllabusService syllabusService,
            CourseNavigationService courseNavigationService,
            WebSearchService webSearchService,
            WrongQuestionService wrongQuestionService,
            MemberNotifier memberNotifier) {
        this.roleGuard = roleGuard;
        this.studyAiService = studyAiService;
        this.draftRepository = draftRepository;
        this.assignmentRepository = assignmentRepository;
        this.memberStatusRepository = memberStatusRepository;
        this.groupMemberRepository = groupMemberRepository;
        this.courseMaterialRepository = courseMaterialRepository;
        this.groupRosterSyncService = groupRosterSyncService;
        this.submissionRosterService = submissionRosterService;
        this.syllabusService = syllabusService;
        this.courseNavigationService = courseNavigationService;
        this.webSearchService = webSearchService;
        this.wrongQuestionService = wrongQuestionService;
        this.memberNotifier = memberNotifier;
    }

    public void registerMember(long groupId, long userId, String userName) {
        groupMemberRepository.upsert(groupId, userId, userName);
    }

    public String handle(long groupId, long senderId, IncomingMessage message) {
        registerMember(groupId, senderId, message.senderName());

        String text = message.text();
        if (roleGuard.canPublishOrClose(senderId) && GroupCommandText.isConfirm(text)) {
            if (draftRepository.findLatest(groupId).isPresent()) {
                return confirmLatestDraft(groupId, senderId);
            }
            if (syllabusService.hasDraft(groupId)) {
                return syllabusService.confirm(groupId);
            }
            return "当前没有待确认的作业或大纲。";
        }

        if (roleGuard.canPublishOrClose(senderId) && GroupCommandText.isDismissSuggestions(text)) {
            return syllabusService.dismiss(groupId);
        }

        if (roleGuard.canPublishOrClose(senderId) && GroupCommandText.isClose(text)) {
            return closeAssignment(groupId, senderId, text);
        }

        if (roleGuard.canPublishOrClose(senderId) && GroupCommandText.isSubmissionRoster(text)) {
            return submissionRosterService.recordFromTeacher(groupId, senderId, message);
        }

        if (roleGuard.isTeacher(senderId) && GroupCommandText.isLearningReport(text)) {
            return courseNavigationService.learningReport(groupId);
        }

        if (roleGuard.canPublishOrClose(senderId) && GroupCommandText.isSyllabus(text)) {
            return syllabusService.capture(groupId, senderId, message);
        }

        if (roleGuard.canPublishOrClose(senderId) && GroupCommandText.isWrongQuestionQuery(text)) {
            return wrongQuestionService.list(groupId);
        }

        if (roleGuard.canPublishOrClose(senderId) && GroupCommandText.isReviewCapture(text)) {
            return wrongQuestionService.capture(groupId, message);
        }

        if (roleGuard.canPublishOrClose(senderId) && message.mentionsBot() && GroupCommandText.isGroupExplain(text)) {
            return explainInGroup(groupId, message);
        }

        if (message.mentionsBot() && GroupCommandText.isSubmit(text)) {
            return "交没交以老师或学习委员发的已交名册为准，我不会按群里这句话改你的状态。";
        }
        if (message.mentionsBot() && GroupCommandText.isPendingQuery(text)) {
            return pendingAnswer(groupId, senderId, roleGuard.canPublishOrClose(senderId));
        }

        if (roleGuard.canPublishOrClose(senderId) && !message.isBlank() && !GroupCommandText.isClassCommand(text)) {
            return createDraftFromNotice(groupId, senderId, message);
        }

        if (!message.mentionsBot()) {
            return null;
        }
        return """
                学习委员班务指令：
                · 老师/委员发通知或截图（可 @ 我）→ 整理确认卡，回复「确认发布」后入库
                · 老师/委员「关闭作业」或「关闭作业 标题」→ 结束对应进行中的班务
                · 老师/委员发「已交名册」或名单截图 → 按名册核对谁交了
                · 老师/委员发大纲，回复「确认发布」写入；发「学情」看匿名计数
                · 老师/委员发「讲评：第3题 多数人错在哪」→ 记下错题，私聊讲题时优先提；发「错题」查看
                · 老师/委员 @ 我问概念（或带「科普」）→ 群里短答并记入课程资料
                · @ 我 +「还没交」→ 群里只报人数，名单私聊发给老师/委员
                """;
    }

    private String explainInGroup(long groupId, IncomingMessage message) {
        StudyAiService.GroupExplain explain = studyAiService.explainInGroup(message);
        String reply = explain.reply();
        String materials = classroomText(groupId);
        boolean missing = reply.contains("没写") || reply.contains("不敢下结论") || reply.contains("资料里没有");
        if (missing && !materials.isBlank()) {
            return "按已有课程资料讲，不改用网上的说法。\n" + ClassroomFirst.NOTE;
        }
        if (missing) {
            String cited = webSearchService.citeIfNeeded(message.text());
            if (!cited.isBlank()) {
                courseMaterialRepository.add(groupId, explain.title(), cited, "检索，不是课程资料");
                return cited;
            }
            return "资料里没写清楚。";
        }
        if (!materials.isBlank()) {
            reply = ClassroomFirst.prefer(reply, materials, explain.source());
        } else {
            String source = explain.source();
            if (source.startsWith("http") && webSearchService.linkAlive(source)) {
                reply = reply + "\n出处：" + source;
            }
        }
        courseMaterialRepository.add(groupId, explain.title(), reply, "群内科普");
        return reply;
    }

    private String classroomText(long groupId) {
        StringBuilder builder = new StringBuilder();
        for (var row : courseMaterialRepository.listRecent(groupId, 5)) {
            builder.append(row.title()).append('：').append(row.content()).append('\n');
        }
        return builder.toString();
    }

    private String createDraftFromNotice(long groupId, long publisherId, IncomingMessage message) {
        StudyAiService.AssignmentExtraction extraction = studyAiService.extractAssignment(message);
        if (!extraction.missingFields().isEmpty()) {
            String missing = String.join("、", extraction.missingFields());
            return "以下信息还不清楚：" + missing + "。请补充后我再生成确认卡。";
        }
        String dueAt = DueAtNormalizer.toCanonicalStorage(extraction.dueAt());
        draftRepository.insert(groupId, publisherId, extraction.title(), extraction.description(), dueAt);
        courseMaterialRepository.add(
                groupId,
                extraction.title(),
                extraction.description(),
                "来自群班务通知：" + message.effectiveText());
        return formatConfirmCard(extraction.withDueAt(dueAt));
    }

    private String confirmLatestDraft(long groupId, long senderId) {
        if (!roleGuard.canPublishOrClose(senderId)) {
            return "你没有权限发布或关闭班务。";
        }
        var draft = draftRepository.findLatest(groupId).orElse(null);
        if (draft == null) {
            return "当前没有待确认的作业草稿。";
        }
        String dueAt = DueAtNormalizer.toCanonicalStorage(draft.dueAt());
        groupRosterSyncService.syncGroupMembers(groupId);
        long assignmentId = assignmentRepository.publish(
                groupId, draft.teacherId(), draft.title(), draft.description(), dueAt);
        var members = groupMemberRepository.listMembers(groupId);
        memberStatusRepository.ensurePendingForAllMembers(assignmentId, groupId, members);
        submissionRosterService.reapplyAfterPublish(groupId);
        draftRepository.delete(draft.id());
        return "已发布作业：《" + draft.title() + "》"
                + (dueAt.isBlank() ? "" : "，截止 " + dueAt);
    }

    private String closeAssignment(long groupId, long senderId, String text) {
        if (!roleGuard.canPublishOrClose(senderId)) {
            return "你没有权限发布或关闭班务。";
        }
        var active = assignmentRepository.findActiveByGroup(groupId);
        if (active.isEmpty()) {
            return "当前没有进行中的作业可关闭。";
        }
        String hint = GroupCommandText.closeHint(text);
        AssignmentRow target = pickAssignment(active, hint);
        if (target == null) {
            return ambiguousAssignmentMessage("关闭", hint, active);
        }
        if (!assignmentRepository.closePublished(target.id())) {
            return "关闭失败，请稍后再试。";
        }
        return "已关闭班务：《" + target.title() + "》，不再跟催与统计为进行中。";
    }

    static AssignmentRow pickAssignment(List<AssignmentRow> active, String hint) {
        if (active.isEmpty()) {
            return null;
        }
        if (hint == null || hint.isBlank()) {
            return active.size() == 1 ? active.getFirst() : null;
        }
        String needle = hint.toLowerCase();
        List<AssignmentRow> matched = active.stream()
                .filter(row -> row.title() != null && row.title().toLowerCase().contains(needle))
                .toList();
        return matched.size() == 1 ? matched.getFirst() : null;
    }

    private static String ambiguousAssignmentMessage(String action, String hint, List<AssignmentRow> active) {
        String listed = formatTitles(active);
        if (hint == null || hint.isBlank()) {
            return "有多项进行中的作业，请写明要" + action + "的标题：\n" + listed;
        }
        return "没有唯一对应「" + hint + "」的进行中作业。当前有：\n" + listed;
    }

    private static String formatTitles(List<AssignmentRow> active) {
        return active.stream()
                .map(row -> "· " + row.title())
                .collect(Collectors.joining("\n"));
    }

    /**
     * 未交情况分两条路：群里只报人数，名单私聊发给提问的老师或学习委员。
     *
     * <p>原实现把全部未交同学的名字发在群里，相当于当众点名；这与「不对外提供个人维度统计」
     * 的边界相冲突，也会让同学下次不敢在群里说话。现在名字只到提问者本人手上。
     */
    private String pendingAnswer(long groupId, long senderId, boolean canSeeDetail) {
        var assignments = assignmentRepository.findActiveByGroup(groupId);
        if (assignments.isEmpty()) {
            return "当前没有进行中的作业。";
        }
        StringBuilder counts = new StringBuilder();
        StringBuilder detail = new StringBuilder();
        boolean anyPending = false;
        for (var assignment : assignments) {
            var pending = memberStatusRepository.listPending(assignment.id());
            if (pending.isEmpty()) {
                counts.append("《").append(assignment.title()).append("》全部已交\n");
                continue;
            }
            anyPending = true;
            int total = Math.max(memberStatusRepository.countMembers(assignment.id()), pending.size());
            counts.append(pendingGroupLine(assignment.title(), pending.size(), total));
            detail.append(pendingDetailText(assignment.title(), pending.stream()
                    .map(row -> displayName(row.userName(), row.userId()))
                    .toList()));
        }
        if (!anyPending) {
            return counts.toString().trim();
        }
        if (!canSeeDetail) {
            return counts.toString().trim()
                    + "\n未交人数只对老师和学习委员可见。你自己还差什么，私聊我发「我还没交什么」。";
        }
        boolean delivered = memberNotifier.notify(senderId, detail.toString().trim());
        return counts.toString().trim()
                + (delivered ? "\n名单已私聊给你，群里不点名。" : "\n名单私聊没发出去，稍后私聊我发「还没交」再取一次。");
    }

    /** 发到群里的那一行：只有人数，没有名字。 */
    static String pendingGroupLine(String title, int pending, int total) {
        return "《" + title + "》还有 " + pending + " 人未交（共 " + total + " 人）\n";
    }

    /** 只发到提问者私聊的名单。 */
    static String pendingDetailText(String title, List<String> names) {
        return "《" + title + "》未交 " + names.size() + " 人：\n"
                + names.stream().map(name -> "· " + name).collect(Collectors.joining("\n"))
                + "\n\n";
    }

    private static String formatConfirmCard(StudyAiService.AssignmentExtraction extraction) {
        return """
                【作业确认卡】
                标题：%s
                事项：%s
                截止：%s
                老师或学习委员回复「确认发布」后才会记入班务。
                """.formatted(
                extraction.title(),
                extraction.description().isBlank() ? "（见通知）" : extraction.description(),
                extraction.dueAt().isBlank() ? "（待补充）" : extraction.dueAt());
    }

    private static String displayName(String userName, long userId) {
        return userName == null || userName.isBlank() ? String.valueOf(userId) : userName;
    }
}
