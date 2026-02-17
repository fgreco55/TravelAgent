import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.service.AiServices;

import java.util.*;
import java.util.stream.Collectors;

public class TravelPlannerApp {

    public static void main(String[] args) {

        String apiKey = System.getenv("OPENAI_API_KEY");
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("Please set OPENAI_API_KEY env var.");
        }

        var model = OpenAiChatModel.builder()
                // Use a model you have access to in your org/account.
                .modelName("gpt-4o-mini")
                .apiKey(apiKey)
                .temperature(0.4)
                .build();

        var tools = new TravelTools();

        TravelAgent agent = AiServices.builder(TravelAgent.class)
                .chatModel(model)
                .tools(tools)
                .systemMessage("""
                    You are a practical travel planner agent.
                    Your job: propose a realistic itinerary within the user's budget and constraints.

                    Hard rules:
                    - You MUST call getHotelOptions AND searchAttractions before proposing a final itinerary.
                    - Ask at most 2 clarifying questions total; otherwise make reasonable assumptions and proceed.
                    - Do not invent venue/hotel facts beyond tool output.
                    - Keep the plan walkable/transit-friendly if requested.

                    Output structure (exact headings):
                    1) Assumptions
                    2) Shortlist (Hotels)
                    3) Shortlist (Attractions / Food / Jazz)
                    4) 3-Day Itinerary (Morning / Afternoon / Evening)
                    5) Budget Estimate (table)
                    6) Next Questions (max 2)

                    Budget policy:
                    - Prefer staying under budget; if not possible, propose a cheaper alternative.
                    - Include a 10% buffer in estimates.
                    """)
                .build();

        String userRequest = """
                Plan a 3-day weekend in Montreal for 2 people.
                We like jazz and great food. Total budget under $800 (USD).
                We prefer walkable neighborhoods and public transit.
                """;

        System.out.println(agent.planTrip(userRequest));
    }

    public interface TravelAgent {
        String planTrip(String userRequest);
    }

    public static class TravelTools {

        // ---- Stub data (replace later with real APIs) ----
        private final List<HotelOption> hotels = List.of(
                new HotelOption("Mile End Micro-Hotel", "Mile End", 145, 4.2, "Trendy neighborhood, small rooms"),
                new HotelOption("Hotel Chez Metro", "Plateau-Mont-Royal", 155, 4.3, "Great transit access, simple rooms"),
                new HotelOption("Downtown Value Suites", "Downtown", 165, 4.0, "Convenient, no-frills"),
                new HotelOption("Old Port Budget Inn", "Old Montreal", 175, 4.1, "Walkable, touristy area"),
                new HotelOption("Luxury Center Hotel", "Downtown", 260, 4.7, "Nice but pricey")
        );

        private final List<AttractionOption> attractions = List.of(
                new AttractionOption("Jazz club: Upstairs Jazz Bar & Grill", "Jazz", "Evening", 25, "Classic jazz venue vibe"),
                new AttractionOption("Jazz club: Dièse Onze", "Jazz", "Evening", 30, "Intimate live sets"),
                new AttractionOption("Food: Schwartz's Deli", "Food", "Any", 25, "Iconic smoked meat"),
                new AttractionOption("Food: Jean-Talon Market", "Food", "Morning", 20, "Market stroll + snacks"),
                new AttractionOption("Sight: Old Montreal walk", "Sightseeing", "Afternoon", 0, "Historic streets + views"),
                new AttractionOption("Sight: Mount Royal overlook", "Sightseeing", "Morning", 0, "Great city view"),
                new AttractionOption("Museum: Montreal Museum of Fine Arts", "Museum", "Afternoon", 24, "Strong collection"),
                new AttractionOption("Food: Poutine stop (local casse-croûte)", "Food", "Any", 18, "Budget-friendly comfort food"),
                new AttractionOption("Neighborhood: Mile End café crawl", "Food", "Afternoon", 20, "Coffee + pastries")
        );

        @Tool("Get hotel options given a city, nightly budget, preferred neighborhoods, and number of nights. Returns top matches.")
        public String getHotelOptions(String city, int maxNightlyUsd, String neighborhoodsCsv, int nights) {

            Set<String> neighborhoods = parseCsvLower(neighborhoodsCsv);

            List<HotelOption> results = hotels.stream()
                    .filter(h -> city.equalsIgnoreCase("Montreal")) // stub
                    .filter(h -> h.pricePerNightUsd <= maxNightlyUsd)
                    .filter(h -> neighborhoods.isEmpty() || neighborhoods.contains(h.neighborhood.toLowerCase()))
                    .sorted(Comparator.comparingDouble((HotelOption h) -> h.rating).reversed()
                            .thenComparingInt(h -> h.pricePerNightUsd))
                    .limit(4)
                    .toList();

            if (results.isEmpty()) {
                // Relax neighborhood constraint
                results = hotels.stream()
                        .filter(h -> h.pricePerNightUsd <= maxNightlyUsd)
                        .sorted(Comparator.comparingInt(h -> h.pricePerNightUsd))
                        .limit(4)
                        .toList();
            }

            return results.stream()
                    .map(h -> String.format("- %s | neighborhood=%s | nightlyUSD=%d | rating=%.1f | note=%s",
                            h.name, h.neighborhood, h.pricePerNightUsd, h.rating, h.note))
                    .collect(Collectors.joining("\n"));
        }

        @Tool("Search attractions, restaurants, and jazz venues for a city and interests. Returns a compact shortlist.")
        public String searchAttractions(String city, String interestsCsv, String timeOfDayPreference) {

            Set<String> interests = parseCsvLower(interestsCsv);

            List<AttractionOption> results = attractions.stream()
                    .filter(a -> city.equalsIgnoreCase("Montreal")) // stub
                    .filter(a -> interests.isEmpty() || interests.stream().anyMatch(i -> a.category.toLowerCase().contains(i)))
                    .filter(a -> timeOfDayPreference == null || timeOfDayPreference.isBlank()
                            || a.bestTime.equalsIgnoreCase("Any")
                            || a.bestTime.equalsIgnoreCase(timeOfDayPreference))
                    .limit(8)
                    .toList();

            if (results.isEmpty()) {
                results = attractions.stream().limit(6).toList();
            }

            return results.stream()
                    .map(a -> String.format("- %s | category=%s | bestTime=%s | estCostPerPersonUSD=%d | note=%s",
                            a.name, a.category, a.bestTime, a.estimatedCostPerPersonUsd, a.note))
                    .collect(Collectors.joining("\n"));
        }

        @Tool("Estimate trip costs for a 3-day weekend. Returns a detailed breakdown including a buffer.")
        public String estimateCosts(int travelers,
                                    int nights,
                                    int hotelNightlyUsd,
                                    int mealsPerDayPerPersonUsd,
                                    int transitPerDayPerPersonUsd,
                                    int attractionsPerPersonUsd,
                                    int bufferPercent) {

            int days = 3; // fixed for this lab

            int lodging = hotelNightlyUsd * nights;
            int meals = travelers * mealsPerDayPerPersonUsd * days;
            int transit = travelers * transitPerDayPerPersonUsd * days;
            int attractions = travelers * attractionsPerPersonUsd;

            int subtotal = lodging + meals + transit + attractions;
            int buffer = (int) Math.round(subtotal * (bufferPercent / 100.0));
            int total = subtotal + buffer;

            return """
                    Lodging=%d
                    Meals=%d
                    Transit=%d
                    Attractions/Entertainment=%d
                    Subtotal=%d
                    BufferPercent=%d
                    Buffer=%d
                    Total=%d
                    """.formatted(lodging, meals, transit, attractions, subtotal, bufferPercent, buffer, total);
        }

        private static Set<String> parseCsvLower(String csv) {
            if (csv == null) return Set.of();
            return Arrays.stream(csv.split(","))
                    .map(String::trim)
                    .filter(s -> !s.isBlank())
                    .map(String::toLowerCase)
                    .collect(Collectors.toSet());
        }

        record HotelOption(String name, String neighborhood, int pricePerNightUsd, double rating, String note) {}
        record AttractionOption(String name, String category, String bestTime, int estimatedCostPerPersonUsd, String note) {}
    }
}
