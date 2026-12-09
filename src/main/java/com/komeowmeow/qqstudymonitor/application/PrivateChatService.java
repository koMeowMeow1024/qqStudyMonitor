package com.komeowmeow.qqstudymonitor.application;

import com.komeowmeow.qqstudymonitor.config.StudyMonitorProperties;
import com.komeowmeow.qqstudymonitor.infrastructure.persistence.CourseMaterialRepository;
import com.komeowmeow.qqstudymonitor.infrastructure.persistence.MemberStatusRepository;
import com.komeowmeow.qqstudymonitor.infrastructure.persistence.PrivateLessonRepository;
import com.komeowmeow.qqstudymonitor.infrastructure.persistence.PrivateMessageRepository;
import com.komeowmeow.qqstudymonitor.infrastructure.persistence.QuestionTopicRepository;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class PrivateChatService {
    private final StudyMonitorProperties properties;
    private final StudyAiService studyAiService;
    private final PrivateMessageRepository privateMessageRepository;
    private final MemberStatusRepository memberStatusRepository;
    private final CourseMaterialRepository courseMaterialRepository;
    private final PrivateLessonRepository privateLessonRepository;
    private final CourseNavigationService courseNavigationService;
    private final QuestionTopicRepository questionTopicRepository;
    private final RoleGuard roleGuard;
    private final TeacherPrivateChatService teacherPrivateChatService;
    private final WebSearchService webSearchService;
    private final WrongQuestionService wrongQuestionService;
    private final StudyQueryAgent studyQueryAgent;

    public PrivateChatService(
            StudyMonitorProperties properties,
            StudyAiService studyAiService,
            PrivateMessageRepository privateMessageRepository,
            MemberStatusRepository memberStatusRepository,
            CourseMaterialRepository courseMaterialRepository,
            PrivateLessonRepository privateLessonRepository,
            CourseNavigationService courseNavigationService,
            QuestionTopicRepository questionTopicRepository,
            RoleGuard roleGuard,
            TeacherPrivateChatService teacherPrivateChatService,
            WebSearchService webSearchService,
            WrongQuestionService wrongQuestionService,
            StudyQueryAgent studyQueryAgent) {
        this.properties = properties;
        this.studyAiService = studyAiService;
        this.privateMessageRepository = privateMessageRepository;
        this.memberStatusRepository = memberStatusRepository;
        this.courseMaterialRepository = courseMaterialRepository;
        this.privateLessonRepository = privateLessonRepository;
        this.courseNavigationService = courseNavigationService;
        this.questionTopicRepository = questionTopicRepository;
        this.roleGuard = roleGuard;
        this.teacherPrivateChatService = teacherPrivateChatService;
        this.webSearchService = webSearchService;
        this.wrongQuestionService = wrongQuestionService;
        this.studyQueryAgent = studyQueryAgent;
    }

    public String handle(long userId, IncomingMessage message) {
        if (roleGuard.isTeacher(userId)) {
            return teacherPrivateChatService.handle(userId, message);
        }
        if (message.isBlank()) {
            return "可以发文字、题目截图，或问我「我还没交什么」。讲到一半可以说「讲细一点」「换种说法」「考我一下」。";
        }

        privateMessageRepository.append(userId, "user", message.effectiveText());

        if (isHomeworkStatusQuery(message.text())) {
            return finish(userId, formatHomeworkStatus(userId), false);
        }
        if (isThisWeekQuery(message.text())) {
            return finish(userId, courseNavigationService.thisWeek(userId), false);
        }
        if (isArrangeQuery(message.text())) {
            return finish(userId, courseNavigationService.arrange(), false);
        }
        if (isBehindQuery(message.text())) {
            return finish(userId, """
                    我不比较谁快谁慢，也不给完成率。
                    想知道这周该做什么，发「这周学什么」；想知道自己还差哪几项，发「我还没交什么」。""", false);
        }
        if (isWrongQuestionQuery(message.text())) {
            return finish(userId, wrongQuestionService.list(primaryGroupId()), false);
        }
        if (StudyQueryAgent.looksLikeQuery(message.text())) {
            return finish(userId, studyQueryAgent.answer(userId, primaryGroupId(), message.text()), false);
        }

        PrivateLesson lesson = privateLessonRepository.find(userId);
        TutorIntent.Turn turn = TutorIntent.detect(message.text(), lesson.awaitingAnswer());
        if (turn == TutorIntent.Turn.MEMORY) {
            return finish(userId, StudyMemory.describe(lesson), false);
        }
        if (turn == TutorIntent.Turn.FORGET) {
            privateLessonRepository.save(StudyMemory.forget(lesson));
            return finish(userId, "这段进度清掉了。已经统计过的知识点人次还在，里面没有你的名字。", false);
        }
        if (turn == TutorIntent.Turn.DEPTH_DOWN || turn == TutorIntent.Turn.DEPTH_UP) {
            int depth = turn == TutorIntent.Turn.DEPTH_DOWN ? lesson.depth() - 1 : lesson.depth() + 1;
            PrivateLesson updated = lesson.withDepth(depth);
            privateLessonRepository.save(updated);
            return finish(userId, "深度档现在是 " + updated.depth() + "（1 通俗，2 上手，3 讲原理）。", true);
        }
        if (TutorIntent.isResume(message.text())) {
            return finish(userId, resume(lesson), false);
        }
        if (TutorIntent.isLessonStart(message.text())) {
            return finish(userId, startLesson(userId, message, lesson), true);
        }
        if (turn == TutorIntent.Turn.LESSON_NEXT) {
            return finish(userId, nextSegment(userId, message, lesson), true);
        }
        if (TutorIntent.needsExistingLesson(turn) && !lesson.hasProgress()) {
            return finish(userId, "先把卡住的题目发我。讲到某一步之后，再说「讲细一点」「换种说法」或「考我一下」。", false);
        }

        String materials = formatMaterials();
        if (lesson.lessonMode() && materials.isBlank() && courseNavigationService.currentPoints(primaryGroupId()).isBlank()) {
            return finish(userId, "这一节资料里还没有，先不开讲。", false);
        }
        var history = privateMessageRepository.recentForUser(userId);
        String wrongQuestions = wrongQuestionService.tutorContext(primaryGroupId());
        StudyAiService.TutorReply tutor = studyAiService.tutorReply(message, materials, wrongQuestions, history, turn, lesson);
        PrivateLesson saved = tutor.lesson();
        String reply = tutor.reply();
        if (lesson.lessonMode() && turn == TutorIntent.Turn.GRADE) {
            if (Boolean.TRUE.equals(tutor.correct())) {
                LessonGate.Advance advance = LessonGate.afterCorrect(lesson);
                saved = advance.lesson();
                reply = reply + "\n" + (advance.finished() ? closeLesson(lesson) : advance.followUp());
            } else {
                saved = LessonGate.stayAfterWrong(lesson);
                reply = reply + "\n先把这一段再看一遍，再答同一道小题：\n" + lesson.currentStep();
            }
        } else if (lesson.lessonMode() && turn == TutorIntent.Turn.TEACH) {
            reply = reply + "\n回到第 " + (lesson.segment() + 1) + " 段：\n" + lesson.currentStep();
            saved = lesson.withTutorFields(lesson.topic(), lesson.currentStep(), lesson.practiceQuestion(), lesson.awaitingAnswer());
        }
        if (!lesson.lessonMode() && turn == TutorIntent.Turn.TEACH) {
            if (materials.isBlank() && reply.contains("没写")) {
                String cited = webSearchService.citeIfNeeded(message.text());
                if (!cited.isBlank()) {
                    reply = cited;
                }
            } else if (!materials.isBlank()) {
                reply = ClassroomFirst.prefer(reply, materials, "");
            }
        }
        privateLessonRepository.save(saved);
        rememberQuestion(userId, message.text());
        return finish(userId, reply, true);
    }

    private String startLesson(long userId, IncomingMessage message, PrivateLesson lesson) {
        long groupId = primaryGroupId();
        String materials = formatMaterials();
        String points = groupId == 0 ? "" : courseNavigationService.currentPoints(groupId);
        if (materials.isBlank() && points.isBlank()) {
            return "这一节资料里还没有，先不开讲。";
        }
        int depth = groupId == 0 ? lesson.depth() : courseNavigationService.defaultDepth(groupId, lesson.depth());
        List<String> segments = studyAiService.planLessonSegments(message.effectiveText(), materials + "\n" + points, depth);
        String joined = PrivateLesson.joinSegments(segments);
        PrivateLesson started = new PrivateLesson(
                userId, message.effectiveText(), segments.getFirst(), "", false, "lesson", 0, depth, joined, lesson.noticeSent());
        privateLessonRepository.save(started);
        rememberQuestion(userId, message.text());
        return segments.getFirst() + "\n看完回复「继续」，我出一道小题。答对才进入下一段。";
    }

    private String nextSegment(long userId, IncomingMessage message, PrivateLesson lesson) {
        List<String> segments = lesson.segmentList();
        if (!lesson.lessonMode() || segments.isEmpty()) {
            return "还没有进行中的课。可以说「讲讲」加上主题，并且大纲或课程资料里要有这一节。";
        }
        if (lesson.awaitingAnswer()) {
            return "先答刚才那道小题。答对才进入下一段。";
        }
        StudyAiService.TutorReply quiz = studyAiService.tutorReply(
                message, formatMaterials(), wrongQuestionService.tutorContext(primaryGroupId()),
                privateMessageRepository.recentForUser(userId), TutorIntent.Turn.QUIZ, lesson);
        String question = quiz.lesson().practiceQuestion();
        PrivateLesson waiting = new PrivateLesson(
                userId, lesson.topic(), lesson.currentStep(), question, true, "lesson", lesson.segment(), lesson.depth(), lesson.segments(), lesson.noticeSent());
        privateLessonRepository.save(waiting);
        return quiz.reply() + "\n答对才进入下一段。";
    }

    private String closeLesson(PrivateLesson lesson) {
        long groupId = primaryGroupId();
        List<CourseMaterialRepository.MaterialRow> rows = groupId == 0
                ? courseMaterialRepository.listRecent(8)
                : courseMaterialRepository.listRecent(groupId, 8);
        List<LessonClose.Snippet> snippets = rows.stream()
                .map(row -> new LessonClose.Snippet(row.title(), row.content() + "\n" + row.sourceNote()))
                .toList();
        return courseNavigationService.closeLesson(groupId, lesson.topic(), lesson.currentStep(), snippets);
    }

    private static String resume(PrivateLesson lesson) {
        if (!lesson.hasProgress()) {
            return "还没有没讲完的题或课。";
        }
        if (lesson.lessonMode()) {
            return "上次讲到第 " + (lesson.segment() + 1) + " 段：\n" + lesson.currentStep();
        }
        StringBuilder builder = new StringBuilder("上次停在：").append(lesson.currentStep());
        if (!lesson.practiceQuestion().isBlank()) {
            builder.append("\n还没答的小题：").append(lesson.practiceQuestion());
        }
        return builder.toString();
    }

    private void rememberQuestion(long userId, String question) {
        long groupId = primaryGroupId();
        if (groupId == 0 || question == null || question.isBlank()) {
            return;
        }
        try {
            StudyAiService.TopicLabel label = studyAiService.classifyTopic(question, courseNavigationService.currentPoints(groupId));
            questionTopicRepository.add(groupId, userId, courseNavigationService.currentUnit(groupId), label.knowledgePoint(), label.stuckLabel());
        } catch (Exception ignored) {
            // 归类失败不影响回复
        }
    }

    private String finish(long userId, String reply, boolean study) {
        PrivateLesson current = privateLessonRepository.find(userId);
        if (study && !current.noticeSent()) {
            reply = "提问会按知识点做匿名统计，给老师看的只有人次和卡点，没有姓名和原话。\n" + reply;
            privateLessonRepository.save(current.withNoticeSent());
        }
        privateMessageRepository.append(userId, "assistant", reply);
        return reply;
    }

    private long primaryGroupId() {
        return properties.getMonitoredGroupIds().isEmpty() ? 0 : properties.getMonitoredGroupIds().getFirst();
    }

    private static boolean isThisWeekQuery(String text) {
        String normalized = text == null ? "" : text.replace(" ", "");
        return normalized.contains("这周学什么") || normalized.contains("本周学什么");
    }

    private static boolean isArrangeQuery(String text) {
        String normalized = text == null ? "" : text.replace(" ", "");
        return normalized.contains("这周怎么排") || normalized.contains("本周怎么排");
    }

    private static boolean isBehindQuery(String text) {
        String normalized = text == null ? "" : text.replace(" ", "");
        return normalized.contains("我落后了吗") || normalized.contains("我落后了");
    }

    private static boolean isWrongQuestionQuery(String text) {
        String normalized = text == null ? "" : text.replace(" ", "");
        return normalized.equals("错题") || normalized.equals("本周错题") || normalized.equals("错题清单");
    }

    private String formatHomeworkStatus(long userId) {
        var pending = memberStatusRepository.listPendingForUser(userId).stream()
                .filter(row -> properties.isMonitoredGroup(row.groupId()))
                .toList();
        if (pending.isEmpty()) {
            return "你没有未交的作业记录。";
        }
        boolean multiGroup = pending.stream().map(MemberStatusRepository.UserAssignmentStatusRow::groupId).distinct().count() > 1;
        StringBuilder builder = new StringBuilder("你还未交的作业：\n");
        for (var row : pending) {
            builder.append("· ");
            if (multiGroup) {
                builder.append("群 ").append(row.groupId()).append(' ');
            }
            builder.append(row.title());
            if (row.dueAt() != null && !row.dueAt().isBlank()) {
                builder.append("（截止 ").append(row.dueAt()).append('）');
            }
            builder.append('\n');
        }
        return builder.toString().trim();
    }

    private String formatMaterials() {
        List<Long> groups = properties.getMonitoredGroupIds();
        StringBuilder builder = new StringBuilder();
        if (groups.isEmpty()) {
            appendMaterials(builder, courseMaterialRepository.listRecent(8));
            return builder.toString();
        }
        for (Long groupId : groups) {
            appendMaterials(builder, courseMaterialRepository.listRecent(groupId, 5));
        }
        return builder.toString();
    }

    private static void appendMaterials(StringBuilder builder, List<CourseMaterialRepository.MaterialRow> materials) {
        for (var row : materials) {
            if (row.groupId() != 0) {
                builder.append("[群 ").append(row.groupId()).append("] ");
            }
            builder.append('-').append(row.title()).append("：").append(row.content());
            if (row.sourceNote() != null && !row.sourceNote().isBlank()) {
                builder.append("（").append(row.sourceNote()).append(')');
            }
            builder.append('\n');
        }
    }

    private static boolean isHomeworkStatusQuery(String text) {
        if (text == null) {
            return false;
        }
        String normalized = text.replace(" ", "");
        return normalized.contains("还没交什么")
                || normalized.contains("未交什么")
                || normalized.contains("缺什么作业")
                || normalized.contains("还有什么要交");
    }
}
