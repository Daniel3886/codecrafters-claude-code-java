import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openai.client.OpenAIClient;
import com.openai.client.okhttp.OpenAIOkHttpClient;
import com.openai.core.JsonObject;
import com.openai.core.JsonString;
import com.openai.core.JsonValue;
import com.openai.models.FunctionDefinition;
import com.openai.models.FunctionParameters;
import com.openai.models.chat.completions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class Main {
    public static void main(String[] args) throws IOException {
        if (args.length < 2 || !"-p".equals(args[0])) {
            System.err.println("Usage: program -p <prompt>");
            System.exit(1);
        }

        String prompt = args[1];

        String apiKey = System.getenv("OPENROUTER_API_KEY");
        String baseUrl = System.getenv("OPENROUTER_BASE_URL");
        if (baseUrl == null || baseUrl.isEmpty()) {
            baseUrl = "https://openrouter.ai/api/v1";
        }

        if (apiKey == null || apiKey.isEmpty()) {
            throw new RuntimeException("OPENROUTER_API_KEY is not set");
        }

        OpenAIClient client = OpenAIOkHttpClient.builder()
                .apiKey(apiKey)
                .baseUrl(baseUrl)
                .build();


        // You can use print statements as follows for debugging, they'll be visible when running tests.
        System.err.println("Logs from your program will appear here!");

        ArrayList<ChatCompletionMessageParam> messages = new ArrayList<>();
        messages.add(
                ChatCompletionMessageParam.ofUser(
                        ChatCompletionUserMessageParam.builder().content(prompt).build()));

        var tools = makeTools();

        while (true) {
            ChatCompletion response =
                    client.chat()
                            .completions()
                            .create(
                                    ChatCompletionCreateParams.builder()
                                            .model("anthropic/claude-haiku-4.5")
                                            .messages(messages)
                                            .tools(tools)
                                            .build());

            if (response.choices().isEmpty()) {
                throw new RuntimeException("no choices in response");
            }

            ChatCompletion.Choice choice = response.choices().getFirst();

            messages.add(ChatCompletionMessageParam.ofAssistant(choice.message().toParam()));


            var toolCalls = choice.message().toolCalls().orElse(List.of());

            if (toolCalls.isEmpty()) {
                System.out.print(choice.message().content().orElse(""));
                break;
            }


            for (ChatCompletionMessageToolCall toolCall : toolCalls) {
                String name = toolCall.function().name();
                String arguments = toolCall.function().arguments();

                String result = switch (name) {
                    case "Read" -> processRead(arguments);
                    case "Write" -> processWrite(arguments);
                    case "Bash" -> processBash(arguments);
                    default -> throw new RuntimeException("Unknown tool: " + name);
                };

                messages.add(
                        ChatCompletionMessageParam.ofTool(
                                ChatCompletionToolMessageParam.builder()
                                        .toolCallId(toolCall.id())
                                        .content(result)
                                        .build())
                );
            }
        }
    }

    private static List<ChatCompletionTool> makeTools() {
        var paramsRead = FunctionParameters.builder()
                .putAdditionalProperty("type", JsonString.of("object"))
                .putAdditionalProperty("properties", JsonObject.of(
                        Map.of(
                                "file_path", JsonObject.of(Map.of(
                                        "type", JsonString.of("string"),
                                        "description", JsonString.of("The path to the file to read")
                                ))
                        )
                ))
                .putAdditionalProperty("required", JsonValue.from(List.of("file_path")))
                .build();

        var paramsWrite = FunctionParameters.builder()
                .putAdditionalProperty("type", JsonString.of("object"))
                .putAdditionalProperty("properties", JsonObject.of(
                        Map.of(
                                "file_path", JsonObject.of(Map.of(
                                        "type", JsonString.of("string"),
                                        "description", JsonString.of("The path of the file to write to")
                                )),
                                "content", JsonObject.of(Map.of(
                                        "type", JsonString.of("string"),
                                        "description", JsonString.of("The content to write to the file")
                                ))

                        )
                ))
                .putAdditionalProperty("required", JsonValue.from(List.of("file_path", "content")))
                .build();

        var paramsBash = FunctionParameters.builder()
                .putAdditionalProperty("type", JsonString.of("object"))
                .putAdditionalProperty("properties", JsonObject.of(
                        Map.of(
                                "command", JsonObject.of(Map.of(
                                        "type", JsonString.of("string"),
                                        "description", JsonString.of("The command to execute")
                                ))

                        )
                ))
                .putAdditionalProperty("required", JsonValue.from(List.of("command")))
                .build();

        var readTool = ChatCompletionTool.builder()
                .type(JsonString.of("function"))
                .function(FunctionDefinition.builder()
                        .name("Read")
                        .description("Read and return the contents of a file")
                        .parameters(paramsRead)
                        .build())
                .build();

        var writeTool = ChatCompletionTool.builder()
                .type(JsonString.of("function"))
                .function(FunctionDefinition.builder()
                        .name("Write")
                        .description("Write content to a file")
                        .parameters(paramsWrite)
                        .build()
                ).build();

        var bashTool = ChatCompletionTool.builder()
                .type(JsonString.of("function"))
                .function(FunctionDefinition.builder()
                        .name("Bash")
                        .description("Execute a shell command")
                        .parameters(paramsBash)
                        .build()
                ).build();

        return List.of(readTool, writeTool, bashTool);
    }

    private static String processRead(String arguments) throws IOException {
        JsonNode jsonNode = new ObjectMapper().readTree(arguments);
        String filePath = jsonNode.get("file_path").asText();

        Path path = Path.of(filePath);
        return Files.readString(path);
    }

    private static String processWrite(String arguments) throws IOException {
        JsonNode jsonNode = new ObjectMapper().readTree(arguments);
        String filePath = jsonNode.get("file_path").asText();
        String content = jsonNode.get("content").asText();

        Files.writeString(Path.of(filePath), content);
        return "File written successfully";
    }

    private static String processBash(String arguments) throws IOException {
        JsonNode jsonNode = new ObjectMapper().readTree(arguments);
        String command = jsonNode.get("command").asText();

        ProcessBuilder processBuilder = new ProcessBuilder("sh", "-c", command);
        processBuilder.redirectErrorStream(true);

        try {
            Process process = processBuilder.start();
            String output = new String(process.getInputStream().readAllBytes());
            int exitCode = process.waitFor();

            return exitCode == 0 ? output : "Command failed with exit code " + exitCode;
        } catch (IOException | InterruptedException e) {
            return "Error executing command: " + e.getMessage();
        }
    }
}
