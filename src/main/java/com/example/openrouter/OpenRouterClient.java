package com.example.openrouter;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.web.bind.annotation.*;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.concurrent.ConcurrentHashMap;
import java.util.List;
import java.util.ArrayList;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import jakarta.servlet.http.HttpServletRequest;
@SpringBootApplication
@RestController
public class OpenRouterClient {
  private static final Map<String, List<JSONObject>> memory = new ConcurrentHashMap<>();
    private static final String API_URL = "https://openrouter.ai/api/v1/chat/completions";
    private static final String MODEL   = "openai/gpt-4o-mini";

    // Secrets come from environment variables (Render settings, or the local .env file). Never type them here.
    @Value("${openrouter.key:}")  private String apiKey;
    @Value("${db.url}")           private String dbUrl;
    @Value("${db.user}")          private String dbUser;
    @Value("${db.password:}")     private String dbPassword;
    @Value("${app.max-requests-per-hour:40}") private int maxPerHour;

    private static final BCryptPasswordEncoder HASHER = new BCryptPasswordEncoder();
    private static final int MAX_MESSAGE_CHARS = 800;
    private static final int MAX_HISTORY = 20;
    private static final Map<String, long[]> HITS = new ConcurrentHashMap<>();

    private Connection db() throws Exception {
      return DriverManager.getConnection(dbUrl, dbUser, dbPassword);
    }

    /** Creates the users table on first start, so a fresh cloud database needs no manual SQL. */
    @EventListener(ApplicationReadyEvent.class)
    public void createTables() {
      try (Connection c = db(); Statement st = c.createStatement()) {
        st.execute("CREATE TABLE IF NOT EXISTS users (" +
          "id INT AUTO_INCREMENT PRIMARY KEY, name VARCHAR(100) NOT NULL, " +
          "email VARCHAR(255) NOT NULL UNIQUE, password VARCHAR(255) NOT NULL)");
        try { st.execute("ALTER TABLE users MODIFY password VARCHAR(255) NOT NULL"); } // room for hashes
        catch (Exception ignored) { }
        System.out.println("Database ready");
      } catch (Exception e) {
        System.out.println("Database not reachable yet: " + e.getMessage());
      }
    }

    /** Simple per-visitor limit so nobody can run up the OpenRouter bill. */
    private boolean overLimit(HttpServletRequest http) {
      String fwd = http.getHeader("X-Forwarded-For");
      String ip = fwd != null ? fwd.split(",")[0].trim() : http.getRemoteAddr();
      long hour = System.currentTimeMillis() / 3_600_000L;
      long[] slot = HITS.compute(ip, (k, v) -> (v == null || v[0] != hour) ? new long[]{hour, 0} : v);
      synchronized (slot) { slot[1]++; return slot[1] > maxPerHour; }
    }

    @GetMapping("/api/health")
    public Map<String, Object> health() { return Map.of("ok", true); }

    @GetMapping("/api/history/{sessionId}")
    public List<Map<String, Object>> history(@PathVariable String sessionId) {
      List<Map<String, Object>> out = new ArrayList<>();
      for (JSONObject m : memory.getOrDefault(sessionId, List.of()))
        if (!"system".equals(m.optString("role"))) out.add(m.toMap());
      return out;
    }

  private static final Map<String, String[]> DIET_FORBIDDEN = Map.of(
    "vegan",  new String[]{"egg","chicken","meat","fish","milk","cheese","butter","ghee","honey","paneer"},
    "veg",    new String[]{"eggs","chicken","meat","fish","seafood"},
    "nonveg", new String[]{});

  private static final Map<String, String[]> ALLERGY_FORBIDDEN = Map.of(
    "dairy", new String[]{"milk","cheese","butter","cream","paneer","yogurt","ghee"},
    "nuts",  new String[]{"almond","cashew","peanut","walnut","pistachio","pinenut"},
    "soy",   new String[]{"soy","tofu","soya"});

  private static final Map<String, String[]> MODE_FORBIDDEN = Map.of(
    "sweet",   new String[]{"omelette","bhurji","fried","curry","rice"},
    "savoury", new String[]{"custard","cake","dessert","pancake"},
    "quick",   new String[]{"biryani","curry","shakshuka","bake"},
    "healthy", new String[]{"fried","butter","cream","cheese"});

  private static final Map<String, String[]> PRICE_FORBIDDEN = Map.of(
    "budget",   new String[]{"salmon","prawns","steak","cheese","nuts"},
    "moderate", new String[]{},
    "luxury",   new String[]{});

  public static void main(String[] args) {
    SpringApplication.run(OpenRouterClient.class, args);
    System.out.println("COOKED backend started");
  }

  // =====================================================================
  // HELPER — callAI(systemPrompt, userMessage)
  // systemPrompt = instructions for the AI (diet, filters etc)
  // userMessage  = what the user actually asked
  // =====================================================================
  private String callAI(String systemPrompt, String userMessage) throws Exception {
    JSONObject body = new JSONObject();
    body.put("max_tokens", 900);
    body.put("model", MODEL);
    body.put("messages", new JSONArray()
      .put(new JSONObject()
        .put("role", "system")
        .put("content", systemPrompt))
      .put(new JSONObject()
        .put("role", "user")
        .put("content", userMessage)));

    HttpRequest req = HttpRequest.newBuilder()
      .uri(URI.create(API_URL))
      .header("Authorization", "Bearer " + apiKey)
      .header("Content-Type", "application/json")
      .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
      .build();

    HttpResponse<String> resp = HttpClient.newHttpClient()
      .send(req, HttpResponse.BodyHandlers.ofString());

    return new JSONObject(resp.body())
      .getJSONArray("choices")
      .getJSONObject(0)
      .getJSONObject("message")
      .getString("content");
  }

  // =====================================================================
  // HELPER — buildFilters(diet, mode, price, allergies)
  // Builds a filter string to pass into the system prompt
  // =====================================================================
  private String buildFilters(String diet, String mode, String price, JSONArray allergies) {
    StringBuilder f = new StringBuilder();
    if (diet != null && !diet.isEmpty())
      f.append(" User diet: strictly ").append(diet).append(" only — never suggest anything outside this.");
    if (mode != null && !mode.isEmpty())
      f.append(" Style: ").append(mode).append(" food only.");
    if (price != null && !price.isEmpty())
      f.append(" Budget: ").append(price).append(" — suggest accordingly.");
    if (allergies != null && allergies.length() > 0) {
      f.append(" Strictly avoid these allergens: ");
      for (int i = 0; i < allergies.length(); i++)
        f.append(allergies.getString(i)).append(i < allergies.length() - 1 ? ", " : ".");
    }
    return f.toString();
  }

  // =====================================================================
  // VALIDATION — checks user message against forbidden words
  // =====================================================================
  /** True when the word appears as a whole word (or plural), not inside another word. */
  private static boolean mentions(String text, String word) {
    return java.util.regex.Pattern.compile("\\b" + java.util.regex.Pattern.quote(word) + "(s|es)?\\b")
        .matcher(text).find();
  }

  private Map<String, Object> validateRequest(
      String diet, String price, JSONArray allergies, String mode, String question) {

    String q = question.toLowerCase();

    if (diet != null && DIET_FORBIDDEN.containsKey(diet))
      for (String item : DIET_FORBIDDEN.get(diet))
        if (q.contains(item))
          return Map.of("response", "You selected " + diet + ". '" + item + "' is not allowed.");

    for (int i = 0; i < allergies.length(); i++) {
      String allergy = allergies.getString(i).toLowerCase();
      if (ALLERGY_FORBIDDEN.containsKey(allergy))
        for (String item : ALLERGY_FORBIDDEN.get(allergy))
          if (q.contains(item))
            return Map.of("response", "No " + allergy + " selected. '" + item + "' is not allowed.");
    }

    if (mode != null && MODE_FORBIDDEN.containsKey(mode))
      for (String item : MODE_FORBIDDEN.get(mode))
        if (mentions(q, item))
          return Map.of("response", mode + " mode selected. '" + item + "' does not match.");

    if (price != null && PRICE_FORBIDDEN.containsKey(price))
      for (String item : PRICE_FORBIDDEN.get(price))
        if (mentions(q, item))
          return Map.of("response", price + " budget selected. '" + item + "' is not suitable.");

    return null;
  }

  // =====================================================================
  // POST /api/chat
  // =====================================================================
  @PostMapping("/api/chat")
public Map<String, Object> chat(@RequestBody Map<String, Object> request, HttpServletRequest http) {
    try {
        if (overLimit(http))
            return Map.of("response", "You've asked a lot this hour. Take a break and try again in a bit.");
        String question = (String) request.get("message");
        if (question == null || question.isBlank())
            return Map.of("response", "Type a question about what you'd like to cook.");
        if (question.length() > MAX_MESSAGE_CHARS)
            question = question.substring(0, MAX_MESSAGE_CHARS);
        String mode = (String) request.get("mode");
        String diet = (String) request.get("diet");
        String price = (String) request.get("price");

        JSONArray allergies = new JSONArray();
        if (request.get("allergies") instanceof java.util.List)
            for (Object a : (java.util.List<?>) request.get("allergies"))
                allergies.put(a.toString());

        Map<String, Object> validation = validateRequest(diet, price, allergies, mode, question);
        if (validation != null) return validation;

        String sessionId = (String) request.get("sessionId");
        if (sessionId == null) sessionId = "default";

        memory.putIfAbsent(sessionId, new ArrayList<>());
        List<JSONObject> history = memory.get(sessionId);

        // system message first, refreshed every turn so changed filters apply straight away
        JSONObject system = new JSONObject()
            .put("role", "system")
            .put("content",
                "You are a helpful cooking assistant. " +
                "Remember user preferences like ingredients they like or dislike. " +
                buildFilters(diet, mode, price, allergies));
        if (history.isEmpty()) history.add(system);
        else history.set(0, system);

        // ✅ user message
        history.add(new JSONObject()
            .put("role", "user")
            .put("content", question)
        );

        // keep the system message plus the most recent turns, so requests stay small
        while (history.size() > MAX_HISTORY + 1) history.remove(1);

        // ✅ send history
        JSONObject body = new JSONObject();
        body.put("model", MODEL);
        body.put("max_tokens", 700);
        body.put("messages", new JSONArray(history));

        HttpRequest req = HttpRequest.newBuilder()
            .uri(URI.create(API_URL))
            .header("Authorization", "Bearer " + apiKey)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
            .build();

        HttpResponse<String> resp = HttpClient.newHttpClient()
            .send(req, HttpResponse.BodyHandlers.ofString());

        String aiReply = new JSONObject(resp.body())
            .getJSONArray("choices")
            .getJSONObject(0)
            .getJSONObject("message")
            .getString("content");

        // ✅ save AI reply
        history.add(new JSONObject()
            .put("role", "assistant")
            .put("content", aiReply)
        );

        return Map.of("response", aiReply);

    } catch (Exception e) {
        e.printStackTrace();
        return Map.of("response", "The kitchen is busy right now. Try again in a moment.");
    }
}

  // =====================================================================
  // POST /api/recipe
  // Detects dish from AI reply then generates full recipe with filters
  // =====================================================================
  @PostMapping("/api/recipe")
  public Map<String, Object> recipe(@RequestBody Map<String, Object> request, HttpServletRequest http) {
    try {
      if (overLimit(http)) return Map.of("recipe", JSONObject.NULL);
      String aiReply = (String) request.get("aiReply");
      if (aiReply == null || aiReply.isBlank())
        return Map.of("recipe", JSONObject.NULL);
      if (aiReply.length() > 4000) aiReply = aiReply.substring(0, 4000);

      String diet  = request.get("diet")  != null ? (String) request.get("diet")  : "";
      String mode  = request.get("mode")  != null ? (String) request.get("mode")  : "";
      String price = request.get("price") != null ? (String) request.get("price") : "";

      JSONArray allergies = new JSONArray();
      if (request.get("allergies") instanceof java.util.List)
        for (Object a : (java.util.List<?>) request.get("allergies"))
          allergies.put(a.toString());

      // Step 1 — detect dish name from AI reply
      String detectRaw = callAI(
        "You are a dish detection assistant. Return only raw JSON, no markdown, no backticks.",
        "Does this text mention or suggest a specific dish or recipe?\n" +
        "If yes return: {\"dish\": \"Dish Name\"}\n" +
        "If no dish return: {\"dish\": null}\n" +
        "Text: \"" + aiReply + "\""
      ).trim();
      detectRaw = detectRaw.replaceAll("(?s)```json|```", "").trim();

      JSONObject detected = new JSONObject(detectRaw);
      if (detected.isNull("dish"))
        return Map.of("recipe", JSONObject.NULL);

      String dish = detected.getString("dish");

      // Step 2 — generate full recipe respecting all filters
      String filters = buildFilters(diet, mode, price, allergies);

      String recipeRaw = callAI(
        "You are a recipe generator. Return only raw JSON. No markdown, no backticks, no explanation." +
        (filters.isEmpty() ? "" : " Strictly follow these rules: " + filters),
        "Generate a recipe for \"" + dish + "\".\n" +
        "Return ONLY this JSON structure:\n" +
        "{\"emoji\":\"\",\"name\":\"\",\"time\":\"\",\"diff\":\"\",\"serv\":\"\",\"ingr\":[],\"steps\":[]}"
      ).trim();
      recipeRaw = recipeRaw.replaceAll("(?s)```json|```", "").trim();

      return Map.of("recipe", new JSONObject(recipeRaw).toMap());

    } catch (Exception e) {
      e.printStackTrace();
      return Map.of("recipe", JSONObject.NULL);
    }
  }

  // =====================================================================
  // POST /api/register
  // =====================================================================
  @PostMapping("/api/register")
  public Map<String, String> register(@RequestBody Map<String, String> request) {
    String name = request.getOrDefault("name", "").trim();
    String email = request.getOrDefault("email", "").trim().toLowerCase();
    String password = request.getOrDefault("password", "");
    if (name.isEmpty() || !email.contains("@") || password.length() < 6)
      return Map.of("status", "fail", "message", "Enter your name, a valid email and a password of at least 6 characters.");

    try (Connection conn = db()) {
      PreparedStatement stmt = conn.prepareStatement(
          "INSERT INTO users (name, email, password) VALUES (?, ?, ?)");
      stmt.setString(1, name);
      stmt.setString(2, email);
      stmt.setString(3, HASHER.encode(password));   // stored scrambled, never as plain text
      stmt.executeUpdate();
      return Map.of("status", "success");
    } catch (java.sql.SQLIntegrityConstraintViolationException dup) {
      return Map.of("status", "fail", "message", "An account with this email already exists. Log in instead.");
    } catch (Exception e) {
      e.printStackTrace();
      return Map.of("status", "fail", "message", "Couldn't create the account right now. Try again in a minute.");
    }
  }

  // =====================================================================
  // POST /api/login
  // =====================================================================
  @PostMapping("/api/login")
  public Map<String, Object> login(@RequestBody Map<String, String> request) {
    String email = request.getOrDefault("email", "").trim().toLowerCase();
    String password = request.getOrDefault("password", "");

    try (Connection conn = db()) {
      PreparedStatement stmt = conn.prepareStatement("SELECT * FROM users WHERE LOWER(email)=?");
      stmt.setString(1, email);
      ResultSet rs = stmt.executeQuery();
      if (rs.next()) {
        String stored = rs.getString("password");
        boolean ok;
        if (stored != null && stored.startsWith("$2")) {
          ok = HASHER.matches(password, stored);
        } else {
          // older local accounts saved before hashing: accept once, then upgrade to a hash
          ok = password.equals(stored);
          if (ok) {
            PreparedStatement up = conn.prepareStatement("UPDATE users SET password=? WHERE id=?");
            up.setString(1, HASHER.encode(password));
            up.setInt(2, rs.getInt("id"));
            up.executeUpdate();
          }
        }
        if (ok) {
          return Map.of(
            "status", "success",
            "userId", rs.getInt("id"),
            "name",   rs.getString("name"),
            "email",  rs.getString("email")
          );
        }
      }
      return Map.of("status", "fail");

    } catch (Exception e) {
      e.printStackTrace();
      return Map.of("status", "fail");
    }
  }
}
