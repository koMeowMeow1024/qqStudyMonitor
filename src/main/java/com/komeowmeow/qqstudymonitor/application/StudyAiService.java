package com.komeowmeow.qqstudymonitor.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.komeowmeow.qqstudymonitor.infrastructure.persistence.PrivateMessageRepository;
import dev.langchain4j.community.model.dashscope.QwenChatModel;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.Content;
import dev.langchain4j.data.message.ImageContent;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.response.ChatResponse;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Service
public class StudyAiService {
    private final QwenChatModel chatModel;
    private final ObjectMapper objectMapper;
    private final String classAffairsPrompt;
    private final String submissionRosterPrompt;
    private final String tutoringPrompt;
    private final String groupExplainPrompt;
    private final String syllabusPrompt;
    private final String lessonPlanPrompt;
    private final String topicClassifyPrompt;
    private final String wrongQuestionPrompt;
    private final String queryPlanPrompt;
    private final long replyTimeoutSeconds;
    private final ExecutorService aiExecutor = Executors.newVirtualThreadPerTaskExecutor();

    public StudyAiService(
            QwenChatModel chatModel,
            ObjectMapper objectMapper,
            @Value("${ai.dashscope.reply-timeout-seconds:90}") long replyTimeoutSeconds) {
        this.chatModel = chatModel;
        this.objectMapper = objectMapper;
        this.replyTimeoutSeconds = replyTimeoutSeconds;
        this.classAffairsPrompt = loadPrompt("prompts/class-affairs-system.txt");
        this.submissionRosterPrompt = loadPrompt("prompts/submission-roster-system.txt");
        this.tutoringPrompt = loadPrompt("prompts/tutoring-system.txt");
        this.groupExplainPrompt = loadPrompt("prompts/group-explain-system.txt");
        this.syllabusPrompt = loadPrompt("prompts/syllabus-system.txt");
        this.lessonPlanPrompt = loadPrompt("prompts/lesson-plan-system.txt");
        this.topicClassifyPrompt = loadPrompt("prompts/topic-classify-system.txt");
        this.wrongQuestionPrompt = loadPrompt("prompts/wrong-question-system.txt");
        this.queryPlanPrompt = loadPrompt("prompts/query-plan-system.txt");
    }

    @PreDestroy
    public void close() {
        aiExecutor.shutdownNow();
    }

    public AssignmentExtraction extractAssignment(IncomingMessage message) {
        String userText = "老师通知内容：\n" + message.effectiveText();
        String raw = chat(classAffairsPrompt, userText, message.images());
        try {
            JsonNode node = objectMapper.readTree(sliceJson(raw));
            String dueAt = DueAtNormalizer.toCanonicalStorage(node.path("due_at").asText(""));
            return new AssignmentExtraction(
                    node.path("title").asText("未命名作业"),
                    node.path("description").asText(""),
                    dueAt,
                    readStringList(node.path("missing_fields")));
        } catch (Exception error) {
            throw new AiReplyException("没能从通知里整理出作业信息，请补充文字说明或更清晰的截图。", error);
        }
    }

    public SubmissionRoster extractSubmissionRoster(IncomingMessage message) {
        String raw = chat(submissionRosterPrompt, "老师发来的名册：\n" + message.effectiveText(), message.images());
        try {
            JsonNode node = objectMapper.readTree(sliceJson(raw));
            return new SubmissionRoster(readStringList(node.path("submitted_names")), node.path("assignment_hint").asText("").trim());
        } catch (Exception error) {
            throw new AiReplyException("没能从名册里认出已交的人，请发文字名单或更清晰的截图。", error);
        }
    }

    public GroupExplain explainInGroup(IncomingMessage message) {
        String raw = chat(groupExplainPrompt, message.effectiveText(), message.images());
        try {
            JsonNode node = objectMapper.readTree(sliceJson(raw));
            String reply = node.path("reply").asText("").trim();
            if (reply.isBlank()) {
                throw new AiReplyException("没能写成科普，请换个问法。", null);
            }
            if (reply.length() > 300) {
                reply = reply.substring(0, 300);
            }
            return new GroupExplain(node.path("title").asText("科普").trim(), reply, node.path("source").asText("").trim());
        } catch (AiReplyException error) {
            throw error;
        } catch (Exception error) {
            throw new AiReplyException("没能写成科普，请换个问法。", error);
        }
    }

    public String extractSyllabusPayload(IncomingMessage message) {
        String raw = chat(syllabusPrompt, message.effectiveText(), message.images());
        try {
            JsonNode node = objectMapper.readTree(sliceJson(raw));
            if (!node.path("weeks").isArray() || node.path("weeks").isEmpty()) {
                throw new AiReplyException("大纲里没有认出周次，请按周写出主题。", null);
            }
            return sliceJson(raw);
        } catch (AiReplyException error) {
            throw error;
        } catch (Exception error) {
            throw new AiReplyException("没能解析大纲，请按周写出主题、知识点和资料链接。", error);
        }
    }

    public List<String> planLessonSegments(String topic, String materials, int depth) {
        String raw = chat(lessonPlanPrompt, "深度档：" + depth + "\n题目：" + topic + "\n资料：\n" + materials, null);
        try {
            JsonNode node = objectMapper.readTree(sliceJson(raw));
            List<String> segments = readStringList(node.path("segments"));
            if (segments.isEmpty()) {
                throw new AiReplyException("这一节没有拆出段落。", null);
            }
            return segments.stream().limit(4).toList();
        } catch (AiReplyException error) {
            throw error;
        } catch (Exception error) {
            throw new AiReplyException("这一节没有拆出段落。", error);
        }
    }

    /**
     * 只读查询规划：模型决定查哪几项，返回的是清单里的名字，不是可以自由发挥的文本。
     * 解析失败就返回空列表，由调用方退回固定顺序——不因为规划失败就不回答。
     */
    public List<String> planQueries(String question, String catalog) {
        try {
            String raw = chat(queryPlanPrompt, "可查项：\n" + catalog + "\n\n同学的问题：\n" + question, null);
            JsonNode node = objectMapper.readTree(sliceJson(raw));
            return readStringList(node.path("probes"));
        } catch (Exception error) {
            return List.of();
        }
    }

    public List<WrongQuestionItem> extractWrongQuestions(IncomingMessage message) {
        String raw = chat(wrongQuestionPrompt, "老师发来的讲评：\n" + message.effectiveText(), message.images());
        try {
            JsonNode node = objectMapper.readTree(sliceJson(raw));
            List<WrongQuestionItem> items = new ArrayList<>();
            for (JsonNode item : node.path("items")) {
                String title = item.path("title").asText("").trim();
                if (title.isBlank()) {
                    continue;
                }
                items.add(new WrongQuestionItem(
                        title,
                        item.path("detail").asText("").trim(),
                        item.path("knowledge_point").asText("").trim()));
            }
            return items.stream().limit(5).toList();
        } catch (Exception error) {
            throw new AiReplyException("没能从讲评里认出题目，请写成「讲评：第3题 多数人错在哪」。", error);
        }
    }

    public TopicLabel classifyTopic(String question, String pointNames) {
        String raw = chat(topicClassifyPrompt, "可选知识点：\n" + pointNames + "\n\n提问：\n" + question, null);
        try {
            JsonNode node = objectMapper.readTree(sliceJson(raw));
            return new TopicLabel(node.path("knowledge_point").asText("").trim(), node.path("stuck_label").asText("").trim());
        } catch (Exception error) {
            return new TopicLabel("", "");
        }
    }

    public TutorReply tutorReply(
            IncomingMessage message,
            String materialsText,
            String wrongQuestions,
            List<PrivateMessageRepository.HistoryRow> history,
            TutorIntent.Turn turn,
            PrivateLesson lesson) {
        String raw = chat(tutoringPrompt,
                buildTutorContext(message, materialsText, wrongQuestions, history, turn, lesson),
                message.images());
        return parseTutorReply(objectMapper, raw, lesson);
    }

    static String buildTutorContext(
            IncomingMessage message,
            String materialsText,
            String wrongQuestions,
            List<PrivateMessageRepository.HistoryRow> history,
            TutorIntent.Turn turn,
            PrivateLesson lesson) {
        StringBuilder context = new StringBuilder();
        context.append("本轮模式：").append(turn.name()).append("\n\n");
        context.append("讲课进度（只属于这位同学）：\n");
        context.append("题目：").append(blankAsNone(lesson.topic())).append('\n');
        context.append("已讲到的步骤：").append(blankAsNone(lesson.currentStep())).append('\n');
        context.append("待答练习：").append(blankAsNone(lesson.practiceQuestion())).append('\n');
        context.append("是否在等练习答案：").append(lesson.awaitingAnswer() ? "是" : "否").append('\n');
        context.append("深度档：").append(lesson.depth()).append("（1 通俗，2 上手，3 讲原理）\n\n");
        if (!materialsText.isBlank()) {
            context.append("本课资料节选：\n").append(materialsText).append("\n\n");
        }
        if (wrongQuestions != null && !wrongQuestions.isBlank()) {
            context.append("本周讲评里全班的共性错题（只有题号和错点，不含任何个人作答）：\n")
                    .append(wrongQuestions).append("\n\n");
        }
        for (PrivateMessageRepository.HistoryRow row : history) {
            String label = "user".equals(row.role()) ? "同学" : "助教";
            context.append(label).append("：").append(row.content()).append('\n');
        }
        context.append("同学当前消息：\n").append(message.effectiveText());
        return context.toString();
    }

    static TutorReply parseTutorReply(ObjectMapper objectMapper, String raw, PrivateLesson previous) {
        try {
            JsonNode node = objectMapper.readTree(sliceJson(raw));
            String reply = node.path("reply").asText("").trim();
            if (reply.isBlank()) {
                throw new AiReplyException("模型没有返回可发给同学的内容，请稍后再试。", null);
            }
            boolean awaiting = node.has("awaiting_answer")
                    ? node.path("awaiting_answer").asBoolean(false)
                    : previous.awaitingAnswer();
            Boolean correct = node.has("correct") ? node.path("correct").asBoolean() : null;
            return new TutorReply(reply, previous.withTutorFields(
                    keepText(node, "topic", previous.topic()),
                    keepText(node, "current_step", previous.currentStep()),
                    keepText(node, "practice_question", previous.practiceQuestion()),
                    awaiting), correct);
        } catch (AiReplyException error) {
            throw error;
        } catch (Exception error) {
            String fallback = raw == null ? "" : raw.trim();
            if (fallback.isBlank()) {
                throw new AiReplyException("模型没有返回内容，请稍后再试。", error);
            }
            return new TutorReply(fallback, previous, null);
        }
    }

    private String chat(String systemPrompt, String userText, List<ImageAttachment> images) {
        List<ChatMessage> messages = new ArrayList<>();
        messages.add(SystemMessage.from(systemPrompt));

        if (images != null && !images.isEmpty()) {
            List<Content> contents = new ArrayList<>();
            contents.add(TextContent.from(userText));
            for (ImageAttachment image : images) {
                contents.add(ImageContent.from(image.base64Data(), image.mimeType()));
            }
            messages.add(UserMessage.from(contents));
        } else {
            messages.add(UserMessage.from(userText));
        }

        try {
            ChatResponse response = CompletableFuture
                    .supplyAsync(() -> chatModel.chat(messages), aiExecutor)
                    .orTimeout(replyTimeoutSeconds, TimeUnit.SECONDS)
                    .join();
            String answer = response.aiMessage().text();
            if (answer == null || answer.isBlank()) {
                throw new AiReplyException("模型没有返回内容，请稍后再试。", null);
            }
            return answer.trim();
        } catch (CompletionException error) {
            Throwable cause = error.getCause() == null ? error : error.getCause();
            if (cause instanceof TimeoutException) {
                throw new AiReplyException(ReplyErrorMessages.toUserMessage(cause), cause);
            }
            throw new AiReplyException("模型调用失败，请稍后再试。", cause);
        }
    }

    private static String sliceJson(String raw) {
        String json = raw == null ? "" : raw.trim();
        int start = json.indexOf('{');
        int end = json.lastIndexOf('}');
        if (start >= 0 && end > start) {
            return json.substring(start, end + 1);
        }
        return json;
    }

    private static String keepText(JsonNode node, String field, String previous) {
        String value = node.path(field).asText("").trim();
        return value.isBlank() ? previous : value;
    }

    private static String blankAsNone(String value) {
        return value == null || value.isBlank() ? "（无）" : value;
    }

    private static List<String> readStringList(JsonNode node) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<String> values = new ArrayList<>();
        node.forEach(item -> {
            String text = item.asText("").trim();
            if (!text.isBlank()) {
                values.add(text);
            }
        });
        return values;
    }

    private static String loadPrompt(String path) {
        try (var input = new ClassPathResource(path).getInputStream()) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8).trim();
        } catch (Exception error) {
            throw new IllegalStateException("无法加载 " + path, error);
        }
    }

    public record SubmissionRoster(List<String> submittedNames, String assignmentHint) {
    }

    public record GroupExplain(String title, String reply, String source) {
    }

    public record TopicLabel(String knowledgePoint, String stuckLabel) {
    }

    public record WrongQuestionItem(String title, String detail, String knowledgePoint) {
    }

    public record TutorReply(String reply, PrivateLesson lesson, Boolean correct) {
        public TutorReply(String reply, PrivateLesson lesson) {
            this(reply, lesson, null);
        }
    }

    public record AssignmentExtraction(String title, String description, String dueAt, List<String> missingFields) {

        public AssignmentExtraction withDueAt(String normalizedDueAt) {
            return new AssignmentExtraction(title, description, normalizedDueAt, missingFields);
        }
    }
}
