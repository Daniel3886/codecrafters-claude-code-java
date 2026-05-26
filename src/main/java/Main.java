import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openai.client.OpenAIClient;
import com.openai.client.okhttp.OpenAIOkHttpClient;
import com.openai.core.JsonField;
import com.openai.core.JsonValue;
import com.openai.models.FunctionDefinition;
import com.openai.models.FunctionParameters;
import com.openai.models.chat.completions.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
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


        ChatCompletion response;
        response = client.chat().completions().create(
                ChatCompletionCreateParams.builder()
                        .model("anthropic/claude-haiku-4.5")
                        .addUserMessage(prompt)
                        .addTool(
                                ChatCompletionTool.builder()
                                        .type(JsonValue.from("function"))
                                        .function(
                                                FunctionDefinition.builder()
                                                        .name("Read")
                                                        .description("Read and return the contents of a file")
                                                        .parameters(
                                                                FunctionParameters.builder()
                                                                        .putAdditionalProperty("type", JsonValue.from("object"))
                                                                        .putAdditionalProperty("properties", JsonValue.from(Map.of(
                                                                                "file_path", Map.of(
                                                                                        "type", "string",
                                                                                        "description", "The path to the file to read"
                                                                                )
                                                                        )))
                                                                        .putAdditionalProperty("required", JsonValue.from(List.of("file_path")))
                                                                        .build()
                                                        )
                                                        .build()
                                        )
                                        .build()
                        )
                        .build()
        );

        ObjectMapper mapper = new ObjectMapper();
        if (response.choices().isEmpty()) {
            throw new RuntimeException("no choices in response");
        }

        // You can use print statements as follows for debugging, they'll be visible when running tests.
        System.err.println("Logs from your program will appear here!");

        ChatCompletionMessage message = response.choices().get(0).message();

        if (message.toolCalls().isPresent()) {
            var toolCall = message.toolCalls().get().getFirst();
            var function = toolCall.function();

            if ("Read".equals(function.name())) {
                JsonNode argsJson = mapper.readTree(function.arguments());

                String filePath = argsJson.path("file_path").asText();

                String contents = Files.readString(Path.of(filePath), StandardCharsets.UTF_8);
                System.out.print(contents);
                return;
            }
        }

        // TODO: Uncomment the line below to pass the first stage
        System.out.print(message.content().orElse(""));
    }
}
