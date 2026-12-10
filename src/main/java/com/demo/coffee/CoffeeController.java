
package com.demo.coffee;

import com.demo.coffee.entity.CoffeeRecommendation;
import com.demo.coffee.repository.CoffeeRecommendationRepository;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/coffee")
public class CoffeeController {

    private final ChatClient chatClient;
    private final CoffeeRecommendationRepository repository;

    // Create ObjectMapper directly
    private final ObjectMapper objectMapper = new ObjectMapper();

    public CoffeeController(
            ChatClient.Builder builder,
            CoffeeRecommendationRepository repository) {

        this.chatClient = builder.build();
        this.repository = repository;
    }

    // ==========================================
    // 1. GET COFFEE HISTORY
    // ==========================================

    @GetMapping("/history")
    public List<CoffeeRecommendation> getHistory() {
        return repository.findAll();
    }

    // ==========================================
    // 2. MOOD-BASED COFFEE RECOMMENDATION
    // ==========================================

    @GetMapping
    public String recommend(
            @RequestParam(defaultValue = "sleepy") String mood,
            @RequestParam(defaultValue = "any") String temperature,
            @RequestParam(defaultValue = "en") String language,
            @RequestParam(defaultValue = "Coffee Barista Special") String coffeeName,
            @RequestParam(defaultValue = "Coffee lover") String customerName) {

        String response = chatClient.prompt()
                .system("""
                    You are Coffee Barista, a creative and knowledgeable coffee expert.

                    Create a complete, realistic recipe for the exact coffee name supplied by the user.
                    Do not rename the coffee.
                    Keep the recipe practical for a home kitchen.
                    Respect the requested hot/cold type and customer's mood.

                    Write the recipe content in the requested language.
                    Keep the following section headings exactly in English:

                    Coffee Name:
                    Ingredients:
                    Preparation Steps:
                    Mood Match:
                    Taste Notes:
                    Coffee Story:

                    Requirements:
                    - Include exactly four numbered preparation steps.
                    - Never omit the coffee name.
                    - Ingredients must include measurements.
                    - Include 4 to 6 ingredients.
                    - Keep each step short and clear.
                    - Do not add extra headings or introductory paragraphs.
                    - Add warm cafe personality.
                    - Do not invent health benefits.
                    """)
                .user("""
                    Customer name: %s
                    Customer mood: %s
                    Requested coffee temperature: %s
                    Selected coffee name (must be used exactly): %s
                    Response language code: %s
                    """.formatted(
                        customerName,
                        mood,
                        temperature,
                        coffeeName,
                        language
                ))
                .call()
                .content();

        CoffeeRecommendation coffee = new CoffeeRecommendation();

        coffee.setMood(mood);
        coffee.setCoffeeType(temperature);
        coffee.setRecommendation(response);

        repository.save(coffee);

        return response;
    }

    // ==========================================
    // 3. PANTRY TO POUR
    // ==========================================

    @PostMapping("/pantry")
    public Map<String, Object> createPantryRecipe(
            @RequestBody PantryRecipeRequest request) {

        // Validate ingredients
        if (request.ingredients() == null ||
                request.ingredients().isEmpty()) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Please provide at least one ingredient."
            );
        }

        List<String> ingredients = request.ingredients()
                .stream()
                .filter(item -> item != null && !item.isBlank())
                .map(String::trim)
                .distinct()
                .collect(Collectors.toList());

        if (ingredients.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Please provide valid ingredients."
            );
        }

        String ingredientsText = String.join(", ", ingredients);

        String requestedTemperature =
                request.temperature() == null
                        ? "any"
                        : request.temperature();

        String language =
                request.language() == null
                        ? "en"
                        : request.language();

        String customerName =
                request.customerName() == null
                        ? "Coffee lover"
                        : request.customerName();

        // Ask Gemini to create a recipe
        String aiResponse = chatClient.prompt()
                .system("""
                    You are Pantry to Pour, the ingredient-aware AI coffee
                    barista inside Coffee Barista.

                    Create one delicious, realistic coffee recipe that a
                    person can prepare in a normal home kitchen.

                    CRITICAL INGREDIENT RULES:

                    - The user's listed ingredients are the ingredients
                      actually available at home.
                    - Build the recipe primarily from those ingredients.
                    - Do not pretend the user owns anything else.
                    - You may include basic water only when genuinely needed.
                    - Do not assume special equipment.
                    - If an ingredient is not in the user's list but would
                      improve the recipe, put it in missingIngredients.
                    - Never make a missing ingredient essential.
                    - Suggest practical substitutions when possible.
                    - Respect the requested hot/cold preference.
                    - If temperature is any, choose what best fits.
                    - Keep preparation simple and safe.
                    - Do not invent health benefits.
                    - Write all human-readable text in the requested language.

                    Return ONLY valid JSON with exactly these keys:

                    {
                      "coffeeName": "Creative recipe name",
                      "type": "hot or cold",
                      "preparationTime": "e.g. 8 minutes",
                      "ingredients": [
                        "quantity + ingredient"
                      ],
                      "steps": [
                        "Step one",
                        "Step two",
                        "Step three",
                        "Step four"
                      ],
                      "taste": "Two short sentences",
                      "story": "A short friendly story",
                      "missingIngredients": [
                        "Optional unavailable ingredient"
                      ]
                    }

                    ADDITIONAL REQUIREMENTS:

                    - Include 4 to 7 measured ingredients.
                    - Every main ingredient must come from the
                      user's list. Water is the only allowed exception.
                    - Provide exactly four preparation steps.
                    - If no extra ingredients are needed,
                      return an empty missingIngredients array.
                    - Do not wrap JSON in Markdown code fences.
                    - Do not add text outside the JSON object.
                    """)
                .user("""
                    Customer name: %s
                    Ingredients available at home: %s
                    Preferred coffee temperature: %s
                    Response language code: %s
                    """.formatted(
                        customerName,
                        ingredientsText,
                        requestedTemperature,
                        language
                ))
                .call()
                .content();

        // Parse Gemini JSON response and save in MySQL
        try {

            String json = aiResponse.trim();

            // Remove Markdown code fences if Gemini includes them
            if (json.startsWith("```")) {
                json = json
                        .replaceFirst("^```(?:json)?\\s*", "")
                        .replaceFirst("\\s*```$", "");
            }

            JsonNode recipe = objectMapper.readTree(json);

            // Validate required recipe fields
            if (recipe == null ||
                    !recipe.hasNonNull("coffeeName") ||
                    !recipe.has("ingredients") ||
                    !recipe.has("steps") ||
                    !recipe.hasNonNull("taste") ||
                    !recipe.hasNonNull("story")) {

                throw new IllegalArgumentException(
                        "AI response is missing required recipe fields."
                );
            }

            // Validate ingredients and preparation steps
            if (!recipe.path("ingredients").isArray() ||
                    !recipe.path("steps").isArray() ||
                    recipe.path("steps").size() != 4) {

                throw new IllegalArgumentException(
                        "AI response must contain ingredients and exactly four steps."
                );
            }

            // Convert JsonNode into a normal Java Map
            Map<String, Object> response = objectMapper.convertValue(
                    recipe,
                    new TypeReference<Map<String, Object>>() {}
            );

            // Save Pantry to Pour recipe in MySQL
            CoffeeRecommendation saved = new CoffeeRecommendation();

            saved.setMood("Pantry to Pour");

            saved.setCoffeeType(
                    recipe.path("type").asText(requestedTemperature)
            );

            saved.setRecommendation(
                    objectMapper.writeValueAsString(recipe)
            );

            repository.save(saved);

            // Return actual recipe JSON to frontend
            return response;

        } catch (Exception exception) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "The AI barista could not format the recipe. Please try again.",
                    exception
            );
        }
    }

    // ==========================================
    // 4. PANTRY REQUEST DATA
    // ==========================================

    public record PantryRecipeRequest(
            List<String> ingredients,
            String temperature,
            String language,
            String customerName
    ) {
    }
}
