package com.jobsearch.job;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Comparator;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

@Slf4j
@Service
@RequiredArgsConstructor
public class JobSearchService {
    private final ChatClient chatClient;
    private final JobListingRepository repository;
    private final JobListingWriter listingWriter;
    private final ObjectMapper objectMapper;

    @Value("${job-search.query}")
    private String query;

    @Value("${job-search.max-results:50}")
    private int maxResults;

    @Value("${job-search.candidate-multiplier:3}")
    private int candidateMultiplier;

    @Value("${job-search.popular-employers:}")
    private String popularEmployers;

    public List<JobListing> searchAndSave() {
        return searchAndSave(query, false);
    }

    public List<JobListing> searchAndSave(boolean force) {
        return searchAndSave(query, force);
    }

    public List<JobListing> searchAndSave(String searchQuery, boolean force) {
        return searchAndSave(searchQuery, maxResults, force);
    }

    public List<JobListing> searchAndSave(String searchQuery, int requestedMaxResults, boolean force) {
        int effectiveMaxResults = Math.max(10, Math.min(50, requestedMaxResults));
        String effectiveQuery = searchQuery == null || searchQuery.isBlank() ? query : searchQuery.trim();
        LocalDate today = LocalDate.now();
        List<JobListing> existing = repository.findBySearchDateOrderByCreatedAtDesc(today);
        if (!force && !existing.isEmpty()) {
            log.info("Listings for {} already exist; skipping duplicate run", today);
            return existing;
        }

        return searchAndSaveForExecution(effectiveQuery, effectiveMaxResults, null);
    }

    public List<JobListing> searchAndSaveForExecution(String searchQuery, int requestedMaxResults,
                                                       Long executionId) {
        int effectiveMaxResults = Math.max(10, Math.min(50, requestedMaxResults));
        String effectiveQuery = searchQuery == null || searchQuery.isBlank() ? query : searchQuery.trim();
        LocalDate today = LocalDate.now();
        List<JobListing> saved = new ArrayList<>();
        for (SearchResult result : searchLiveListings(effectiveQuery, effectiveMaxResults)) {
            Map<String, Object> summary = summarizeWithFallback(result);
            if (summary != null && !summary.isEmpty()) {
                JobListing listing = new JobListing(today, result.title(), result.url(), summary);
                listing.setExecutionId(executionId);
                saved.add(listingWriter.save(listing));
            }
        }
        log.info("Saved {} listings for '{}' on {}", saved.size(), effectiveQuery, today);
        return saved;
    }

    public List<JobListing> getByDate(LocalDate date) {
        return repository.findFirstBySearchDateOrderByCreatedAtDescIdDesc(date)
                .map(latest -> latest.getExecutionId() == null
                        ? repository.findBySearchDateAndExecutionIdIsNullOrderByCreatedAtDesc(date)
                        : repository.findByExecutionIdOrderByCreatedAtDesc(latest.getExecutionId()))
                .orElseGet(List::of);
    }

    public List<JobListing> getByExecutionId(Long executionId) {
        return repository.findByExecutionIdOrderByCreatedAtDesc(executionId);
    }

    private List<SearchResult> searchLiveListings(String searchQuery) {
        return searchLiveListings(searchQuery, maxResults);
    }

    private List<SearchResult> searchLiveListings(String searchQuery, int effectiveMaxResults) {
        int candidatePoolSize = effectiveMaxResults * Math.max(3, candidateMultiplier);
        List<SearchResult> results = new ArrayList<>();
        List<Future<SearchResult>> details = new ArrayList<>();
        ExecutorService detailExecutor = Executors.newFixedThreadPool(4);
        try {
            HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(20))
                    .build();

            for (int start = 0; start <= 100 && results.size() < candidatePoolSize; start += 10) {
                String feedUrl = "https://www.linkedin.com/jobs-guest/jobs/api/seeMoreJobPostings/search?"
                        + "keywords=" + URLEncoder.encode(searchQuery, StandardCharsets.UTF_8)
                        + "&location=" + URLEncoder.encode("Dallas, Texas", StandardCharsets.UTF_8)
                        + "&start=" + start;

                HttpRequest request = HttpRequest.newBuilder(URI.create(feedUrl))
                        .timeout(Duration.ofSeconds(30))
                        .header("User-Agent", "Mozilla/5.0")
                        .GET().build();
                HttpResponse<String> response = client.send(request,
                        HttpResponse.BodyHandlers.ofString());
                requireSuccessfulResponse(response);

                String html = response.body();
                Pattern cardPattern = Pattern.compile("<li>\\s*<div class=\"base-card[^>]*>(.*?)</li>", Pattern.DOTALL);
                Matcher cardMatcher = cardPattern.matcher(html);

                while (cardMatcher.find() && results.size() < candidatePoolSize) {
                    String card = cardMatcher.group(1);
                    String url = extract(card, "class=\"base-card__full-link[^\"]*\"[^>]*href=\"([^\"]+)\"");
                    String title = stripHtml(extract(card, "base-search-card__title[^>]*>(.*?)</h3>"));
                    String location = stripHtml(extract(card, "job-search-card__location[^>]*>(.*?)</span>"));
                    String employer = stripHtml(extract(card, "base-search-card__subtitle[^>]*>(.*?)</h4>"));

                    url = htmlUnescape(url);
                    final String finalUrl = url;
                    String searchable = (title + " " + location).toLowerCase();
                    boolean roleMatch = true;
                    boolean dallasMatch = searchable.contains("dallas")
                            || searchable.contains("texas")
                            || searchable.contains("tx");
                    boolean duplicate = results.stream()
                            .anyMatch(existing -> existing.url().equals(finalUrl));

                    if (!title.isBlank() && roleMatch && dallasMatch
                            && finalUrl.startsWith("https://www.linkedin.com/jobs/view/")
                            && !duplicate) {
                        String cardDetails = "Employer: " + employer + " | Location: " + location;
                        results.add(new SearchResult(title, finalUrl, cardDetails));
                        details.add(detailExecutor.submit(() -> new SearchResult(title, finalUrl,
                                fetchListingDescription(client, finalUrl, cardDetails))));
                    }
                }
            }

            if (popularEmployers != null) {
                for (String employer : popularEmployers.split(",")) {
                    String priorityEmployer = employer.trim();
                    if (priorityEmployer.isEmpty()) continue;

                    String priorityUrl = "https://www.linkedin.com/jobs-guest/jobs/api/seeMoreJobPostings/search?"
                            + "keywords=" + URLEncoder.encode(searchQuery + " " + priorityEmployer, StandardCharsets.UTF_8)
                            + "&location=" + URLEncoder.encode("Dallas, Texas", StandardCharsets.UTF_8)
                            + "&start=0";
                    HttpRequest priorityRequest = HttpRequest.newBuilder(URI.create(priorityUrl))
                            .timeout(Duration.ofSeconds(30))
                            .header("User-Agent", "Mozilla/5.0")
                            .GET().build();
                    HttpResponse<String> priorityResponse = client.send(priorityRequest,
                            HttpResponse.BodyHandlers.ofString());
                    requireSuccessfulResponse(priorityResponse);

                    Matcher cards = Pattern.compile("<li>\\s*<div class=\"base-card[^>]*>(.*?)</li>", Pattern.DOTALL)
                            .matcher(priorityResponse.body());
                    while (cards.find()) {
                        String card = cards.group(1);
                        String url = htmlUnescape(extract(card,
                                "class=\"base-card__full-link[^\"]*\"[^>]*href=\"([^\"]+)\""));
                        String title = stripHtml(extract(card, "base-search-card__title[^>]*>(.*?)</h3>"));
                        String location = stripHtml(extract(card, "job-search-card__location[^>]*>(.*?)</span>"));
                        String cardEmployer = stripHtml(extract(card, "base-search-card__subtitle[^>]*>(.*?)</h4>"));
                        String searchable = (title + " " + location).toLowerCase();
                        boolean duplicate = results.stream().anyMatch(existing -> existing.url().equals(url));
                        if (!title.isBlank() && (searchable.contains("dallas") || searchable.contains("texas") || searchable.contains("tx"))
                                && url.startsWith("https://www.linkedin.com/jobs/view/") && !duplicate) {
                            String cardDetails = "Employer: " + cardEmployer + " | Location: " + location;
                            results.add(new SearchResult(title, url, cardDetails));
                            details.add(detailExecutor.submit(() -> new SearchResult(title, url,
                                    fetchListingDescription(client, url, cardDetails))));
                        }
                        if (results.size() >= candidatePoolSize * 2) break;
                    }
                }
            }
            for (int i = 0; i < details.size(); i++) {
                results.set(i, details.get(i).get());
            }
        } catch (Exception ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new IllegalStateException("Live job listing search failed", ex);
        } finally {
            detailExecutor.shutdownNow();
        }

        results.sort(Comparator
                .comparingInt((SearchResult result) -> employerPriority(result.description()))
                .reversed());

        List<SearchResult> ranked = rankDiverseResults(results, effectiveMaxResults);

        log.info("Employer-priority ranking selected {} of {} candidates", ranked.size(), results.size());
        return new ArrayList<>(ranked);
    }

    private static void requireSuccessfulResponse(HttpResponse<?> response) {
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("LinkedIn search returned HTTP " + response.statusCode());
        }
    }

    private List<SearchResult> rankDiverseResults(List<SearchResult> candidates, int resultLimit) {
        List<SearchResult> ranked = new ArrayList<>();
        String[][] priorityEmployers = {
            {"JPMorgan", "4"}, {"Wells Fargo", "2"}, {"Citi", "2"},
            {"Capital One", "2"}, {"Bank of America", "2"},
            {"Amazon", "2"}, {"Microsoft", "1"}, {"Google", "1"},
            {"State Farm", "1"}, {"AT&T", "1"}
        };

        for (String[] priority : priorityEmployers) {
            int slotCount = Integer.parseInt(priority[1]);
            int added = 0;
            for (SearchResult candidate : candidates) {
                if (ranked.size() >= resultLimit || added >= slotCount) break;
                if (employerMatches(candidate.description(), priority[0]) && !ranked.contains(candidate)) {
                    ranked.add(candidate);
                    added++;
                }
            }
        }

        for (SearchResult candidate : candidates) {
            if (ranked.size() >= resultLimit) break;
            boolean alreadyPriority = ranked.contains(candidate);
            boolean fillsOtherPriority = employerPriority(candidate.description()) > 0;
            if (!alreadyPriority && !fillsOtherPriority) ranked.add(candidate);
        }

        for (SearchResult candidate : candidates) {
            if (ranked.size() >= resultLimit) break;
            if (!ranked.contains(candidate)) ranked.add(candidate);
        }
        return ranked;
    }

    private boolean employerMatches(String description, String employer) {
        String text = description == null ? "" : description.toLowerCase();
        String alias = employer.toLowerCase();
        if (alias.contains("jpmorgan")) {
            return text.contains("jpmorgan") || text.contains("jp morgan") || text.contains("j.p. morgan");
        }
        if (alias.contains("wells fargo")) {
            return text.contains("wells fargo");
        }
        if (alias.equals("citi")) return text.contains("citi") || text.contains("citigroup");
        if (alias.equals("capital one")) return text.contains("capital one");
        if (alias.toLowerCase().contains("bank of america")) return text.contains("bank of america") || text.contains("bofa");
        if (alias.equals("amazon")) return text.contains("amazon") || text.contains("aws");
        return text.contains(alias);
    }

    private int employerPriority(String description) {
        String text = description == null ? "" : description.toLowerCase();
        if (text.contains("jpmorgan") || text.contains("jp morgan") || text.contains("j.p. morgan")) return 1000;
        if (text.contains("wells fargo")) return 950;
        if (text.contains("citi") || text.contains("citigroup")) return 900;
        if (text.contains("capital one")) return 880;
        if (text.contains("bank of america") || text.contains("bofa")) return 870;
        String[] employers = popularEmployers == null ? new String[0]
                : popularEmployers.split(",");
        for (int i = 0; i < employers.length; i++) {
            String employer = employers[i].trim().toLowerCase();
            if (!employer.isEmpty() && text.contains(employer)) {
                return employers.length - i;
            }
        }
        return 0;
    }

    private String fetchListingDescription(HttpClient client, String url, String cardDetails) {
        Matcher idMatcher = Pattern.compile("/jobs/view/[^-]*-(\\d+)(?:\\?|$)")
                .matcher(url);
        if (!idMatcher.find()) {
            Matcher fallback = Pattern.compile("-(\\d+)(?:\\?|$)").matcher(url);
            if (!fallback.find()) {
                return cardDetails;
            }
            idMatcher = fallback;
        }

        try {
            String detailUrl = "https://www.linkedin.com/jobs-guest/jobs/api/jobPosting/"
                    + idMatcher.group(1);
            HttpRequest request = HttpRequest.newBuilder(URI.create(detailUrl))
                    .timeout(Duration.ofSeconds(30))
                    .header("User-Agent", "Mozilla/5.0")
                    .GET().build();
            HttpResponse<String> response = client.send(request,
                    HttpResponse.BodyHandlers.ofString());
            requireSuccessfulResponse(response);

            Matcher ldJsonMatcher = Pattern.compile(
                    "<script[^>]*type=\"application/ld\\+json\"[^>]*>(.*?)</script>",
                    Pattern.DOTALL | Pattern.CASE_INSENSITIVE).matcher(response.body());
            if (ldJsonMatcher.find()) {
                Map<String, Object> posting = objectMapper.readValue(
                        ldJsonMatcher.group(1).strip(),
                        new TypeReference<LinkedHashMap<String, Object>>() {});

                String employer = extractJsonName(posting.get("hiringOrganization"));
                String location = extractJsonLocation(posting.get("jobLocation"));
                String title = value(posting.get("title"));
                String description = htmlUnescape(value(posting.get("description")));
                description = stripHtml(description);

                String compensation = extractJsonCompensation(posting);
                String skills = value(posting.get("skills"));
                String education = extractJsonEducation(posting.get("educationRequirements"));

                return cardDetails
                        + "\nEmployer: " + (employer.isBlank() ? "Not stated" : employer)
                        + "\nLocation: " + (location.isBlank() ? "Not stated" : location)
                        + "\nTitle: " + (title.isBlank() ? "Not stated" : title)
                        + "\nCompensation: " + compensation
                        + "\nSkills: " + (skills.isBlank() ? "Not stated" : skills)
                        + "\nEducation: " + education
                        + "\nDescriptionHtml: " + htmlUnescape(value(posting.get("description")))
                        + "\nDescription: " + description;
            }

            Matcher descriptionMatcher = Pattern.compile(
                    "<section class=\"show-more-less-html[^>]*>(.*?)</section>", Pattern.DOTALL)
                    .matcher(response.body());
            if (descriptionMatcher.find()) {
                String description = stripHtml(descriptionMatcher.group(1));
                if (!description.isBlank()) {
                    return cardDetails + "\nDescription: " + description;
                }
            }
        } catch (Exception ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.warn("Could not fetch LinkedIn detail for {}", url, ex);
        }
        return cardDetails;
    }

    private static String extract(String text, String pattern) {
        Matcher matcher = Pattern.compile(pattern, Pattern.DOTALL).matcher(text);
        return matcher.find() ? matcher.group(1) : "";
    }

    private static String stripHtml(String text) {
        text = htmlUnescape(text);
        return text.replaceAll("(?i)<li[^>]*>", " ")
                .replaceAll("(?i)</li>", ". ")
                .replaceAll("(?i)<br\\s*/?>", ". ")
                .replaceAll("<[^>]*>", " ")
                .replaceAll("\\s+", " ").strip();
    }

    private static String htmlUnescape(String text) {
        return text.replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#39;", "'");
    }

    private static String value(Object value) {
        return value == null ? "" : String.valueOf(value).strip();
    }

    private static String extractJsonName(Object organization) {
        if (organization instanceof Map<?, ?> map) {
            return value(map.get("name"));
        }
        return "";
    }

    private static String extractJsonLocation(Object jobLocation) {
        if (!(jobLocation instanceof Map<?, ?> place)) {
            return "";
        }
        Object addressValue = place.get("address");
        if (!(addressValue instanceof Map<?, ?> address)) {
            return "";
        }
        String city = value(address.get("addressLocality"));
        String region = value(address.get("addressRegion"));
        if (!city.isBlank() && !region.isBlank()) {
            return city + ", " + region;
        }
        return !city.isBlank() ? city : region;
    }

    private static String extractJsonEducation(Object education) {
        if (education instanceof Map<?, ?> map) {
            String category = value(map.get("credentialCategory"));
            return category.isBlank() ? "Not stated" : category;
        }
        if (education != null) {
            String text = value(education);
            return text.isBlank() ? "Not stated" : text;
        }
        return "Not stated";
    }

    private static String extractJsonCompensation(Map<String, Object> posting) {
        Object baseSalary = posting.get("baseSalary");
        if (baseSalary instanceof Map<?, ?> salary) {
            Object value = salary.get("value");
            if (value instanceof Map<?, ?> range) {
                String min = value(range.get("minValue"));
                String max = value(range.get("maxValue"));
                if (!min.isBlank() || !max.isBlank()) {
                    return (min.isBlank() ? "" : "$" + min)
                            + (!max.isBlank() ? " - $" + max : "");
                }
            }
            String direct = value(salary.get("value"));
            if (!direct.isBlank()) {
                return direct;
            }
        }
        String description = value(posting.get("description"));
        Matcher range = Pattern.compile("(?i)(?<!\\d)(\\d{6,7}\\s+(?:to|-|â€“)\\s+\\d{6,7})(?!\\d)")
                .matcher(description);
        if (range.find()) {
            return range.group(1).replace("â€“", "-");
        }
        return "Not stated";
    }

    private static void mergeMissing(Map<String, Object> summary, Map<String, Object> fallback,
                                     String field) {
        Object value = summary.get(field);
        boolean missing = value == null
                || String.valueOf(value).isBlank()
                || "[]".equals(String.valueOf(value).replace(" ", ""))
                || String.valueOf(value).contains("Not stated");
        if (missing) {
            summary.put(field, fallback.get(field));
        }
    }

    private Map<String, Object> summarizeWithFallback(SearchResult listing) {
        Map<String, Object> fallback = fallbackSummary(listing);
        Map<String, Object> summary;
        try {
            summary = summarize(listing);
        } catch (Exception ex) {
            log.warn("AI summarization failed for {}; using extracted listing details",
                    listing.url(), ex);
            return fallback;
        }

        if (summary == null) {
            log.warn("AI summarization returned no result for {}; using extracted listing details",
                    listing.url());
            return fallback;
        }
        for (String field : List.of("role", "employer", "location", "compensation",
                "responsibilities", "requirements", "benefits")) {
            mergeMissing(summary, fallback, field);
        }
        summary.putIfAbsent("sourceUrl", listing.url());
        summary.putIfAbsent("verification", "unverified listing details");
        return summary;
    }

    private Map<String, Object> summarize(SearchResult listing) throws Exception {
        String prompt = """
                Summarize the supplied job listing as valid JSON. Extract requirements from the
                entire listing, even when the section heading varies. Treat headings such as
                Qualifications, Required or Basic Qualifications, Minimum Requirements,
                Required Skills, Required Experience, What You'll Need, What You Bring,
                What You'll Bring, Candidate Requirements, About You, and What We're Looking
                For as requirement sections. Preserve whether each item is required or preferred.
                Title: %s
                URL: %s
                Listing text: %s

                Return only JSON with this schema:
                {
                  "role": "string",
                  "employer": "string or Not stated",
                  "location": "string or Not stated",
                  "compensation": "string or Not stated",
                  "responsibilities": ["string"],
                  "requirements": ["string"],
                  "benefits": ["string"],
                  "verification": "unverified listing details"
                }

                Use only facts present in the supplied text. Mark missing values as "Not stated".
                Use arrays of concise strings for responsibilities, requirements, and benefits.
                Do not use Markdown, comments, or text outside the JSON object.
                """.formatted(listing.title(), listing.url(),
                // The HTML copy duplicates the plain description and overflows the model context
                listing.description().replaceAll("(?s)\nDescriptionHtml: .*?(?=\nDescription: )", ""));

        String response = chatClient.prompt().user(prompt).call().content();
        if (response == null || response.isBlank()) {
            throw new IllegalStateException("Ollama returned an empty job summary");
        }
        String json = response.strip();
        if (json.startsWith("```")) {
            json = json.replaceAll("(?s)^```(?:json)?\\s*", "").replaceAll("\\s*```$", "");
        }
        return objectMapper.readValue(json, new TypeReference<LinkedHashMap<String, Object>>() {});
    }

    private Map<String, Object> fallbackSummary(SearchResult listing) {
        Map<String, Object> summary = new LinkedHashMap<>();
        String text = listing.description();

        summary.put("role", listing.title());
        summary.put("employer", extractLabel(text, "Employer"));
        summary.put("location", extractLabel(text, "Location"));
        summary.put("compensation", extractCompensation(text));
        summary.put("responsibilities", extractNumberedItems(text,
                extractSectionItems(text, "Essential Functions", "Qualifications|Preferred Qualifications")));
        summary.put("requirements", extractRequirementItems(text));
        summary.put("benefits", extractBenefits(text));
        summary.put("sourceUrl", listing.url());
        summary.put("verification", "unverified listing details");
        return summary;
    }

    private static String extractLabel(String text, String label) {
        Matcher matcher = Pattern.compile("(?i)" + label + "\\s*:\\s*([^|\\n]+)")
                .matcher(text);
        if (matcher.find()) {
            String value = matcher.group(1).strip();
            if (!value.isBlank()) {
                return value;
            }
        }
        return "Not stated";
    }

    private static String extractCompensation(String text) {
        Matcher labeled = Pattern.compile("(?i)Compensation\\s*:\\s*([^\\n]+)").matcher(text);
        if (labeled.find()) {
            String value = labeled.group(1).strip();
            if (!value.isBlank() && !value.equals("Not stated")) {
                return value;
            }
        }
        Matcher salaryRange = Pattern.compile("(?i)(?<!\\d)(\\d{6,7}\\s+(?:to|-|â€“)\\s+\\d{6,7})(?!\\d)")
                .matcher(text);
        if (salaryRange.find()) {
            return salaryRange.group(1).replace("â€“", "-");
        }
        Matcher dollar = Pattern.compile("(?i)(\\$[0-9,.]+(?:[^.]{0,80})?(?:salary|bonus|hour|year)?)")
                .matcher(text);
        return dollar.find() ? dollar.group(1).strip() : "Not stated";
    }

    private static List<String> extractNumberedItems(String text, List<String> sectionItems) {
        if (!sectionItems.equals(List.of("Not stated"))) {
            return sectionItems;
        }
        List<String> items = new ArrayList<>();
        Matcher numbered = Pattern.compile("(?:^|\\s)([1-9]\\d*)\\.\\s+([^\\d].{12,180}?)(?=\\s+[1-9]\\d*\\.|\\s+(?:Job Description|Benefits|The base compensation)|$)")
                .matcher(text);
        while (numbered.find()) {
            String item = numbered.group(2).replaceAll("\\s+", " ").strip();
            items.add(item);
            if (items.size() == 12) break;
        }
        if (items.isEmpty()) {
            Matcher description = Pattern.compile("(?i)Job Description\\s*:\\s*([^.]*(?:\\.[^.]{12,80}){0,5})")
                    .matcher(text);
            if (description.find()) {
                for (String item : description.group(1).split("(?<=[.!])\\s+")) {
                    item = item.replaceAll("\\s+", " ").strip();
                    if (item.length() >= 12) items.add(item);
                    if (items.size() == 8) break;
                }
            }
        }
        return items.isEmpty() ? List.of("Not stated") : items;
    }

    private static String cleanRequirementItem(String item) {
        item = htmlUnescape(item)
                .replace("\u00a0", " ")
                .replaceAll("(?i)^,?\\s*(?:Required|Basic|Minimum|Recommended)?\\s*(?:Qualifications|Requirements|What You(?:'ll| Will) Need|What You Bring)[,:]?\\s*(?:Capabilities,?\\s*)?(?:And\\s+)?Skills\\.?\\s*", "")
                .replaceAll("(?i)^,?\\s*(?:Required|Basic|Minimum|Recommended)?\\s*(?:Qualifications|Requirements|What You(?:'ll| Will) Need|What You Bring)\\.?\\s*", "")
                .replaceAll("^[.\\-–—• ]+", "")
                .replaceAll("\\s+", " ").strip();
        return item;
    }

    static List<String> extractRequirementItems(String text) {
        List<String> items = new ArrayList<>();

        String heading = "(?:Required Qualifications|Basic Qualifications|Minimum Qualifications|Recommended Qualifications|Qualifications and (?:Capabilities and )?Skills|Qualifications and Skills|Key Qualifications|Minimum Requirements|Candidate Requirements|Required Experience|Preferred Experience|Experience and Skills|Education and Experience|Required Skills|Preferred Skills|Your Qualifications|What (?:you'll need|you will need|you bring|you'll bring)|What You(?:'ll Need| Will Need| Bring)|What We're Looking For|What We Are Looking For|What Success Looks Like|About You|Qualifications|Requirements)";

        Matcher requiredHtml = Pattern.compile(
                "(?is)(?:" + heading + ").{0,600}<ul[^>]*>(.*?)</ul>").matcher(text);
        if (requiredHtml.find()) {
            Matcher li = Pattern.compile("(?is)<li[^>]*>(.*?)</li>").matcher(requiredHtml.group(1));
            while (li.find()) addRequirement(items, stripHtml(li.group(1)));
        }

        if (items.isEmpty()) {
            String plainText = stripHtml(text);
            Matcher section = Pattern.compile(
                    "(?is)(?:" + heading + ")\\s*:?\\s*(.*?)(?=(?:Preferred Qualifications|Preferred Skills|Preferred Experience|Recommended Qualifications|Responsibilities|Job Description|Benefits|Equal Employment|Equal Opportunity|We offer|About|Additional Information|$))")
                    .matcher(plainText);
            if (section.find()) {
                String rawSection = stripHtml(section.group(1));
                for (String item : rawSection.split("(?<=[.!])\\s+(?=[A-Z]|\\d+\\+)|(?:<br>|\\n|•|&#8226;|;)")) {
                    addRequirement(items, item);
                    if (items.size() == 20) break;
                }
            }
        }

        if (items.isEmpty()) {
            Matcher allLists = Pattern.compile("(?is)<li[^>]*>(.*?)</li>").matcher(text);
            while (allLists.find()) {
                String item = cleanRequirementItem(stripHtml(allLists.group(1)));
                if (item.toLowerCase().matches(".*(experience|skills?|degree|bachelor|master|certif|clearance|knowledge|years?|formal training|capabilities|responsible ai|java|python|aws|cloud|kubernetes|ci/cd|sql|programming|scripting).*")) {
                    addRequirement(items, item);
                }
                if (items.size() == 20) break;
            }
        }

        if (items.isEmpty()) {
            String plain = stripHtml(text);
            Pattern requirementPattern = Pattern.compile("(?is)([^.!]{12,240}(?:years?|experience|formal training|certification|degree|bachelor|master|programming|scripting|responsible ai|java|python|aws|kafka|sql|cloud)[^.!]{0,180}[.!])");
            Matcher matcher = requirementPattern.matcher(plain);
            while (matcher.find()) {
                addRequirement(items, matcher.group(1));
                if (items.size() == 12) break;
            }
        }

        return items.isEmpty() ? List.of("Not stated") : items;
    }

    private static void addRequirement(List<String> items, String raw) {
        String item = cleanRequirementItem(raw);
        if (item.length() >= 12 && !items.contains(item)) items.add(item);
    }

    private static List<String> extractBenefits(String text) {
        Matcher benefits = Pattern.compile("(?is)Benefits\\s*:?\\s*(.*?)(?:Important Notice|Disclaimers|Equal Opportunity)").matcher(text);
        if (!benefits.find()) {
            Matcher bonus = Pattern.compile("(?i)([^.]{0,100}sign on bonus[^.]*\\.)").matcher(text);
            if (bonus.find()) return List.of(bonus.group(1).strip());
            return List.of("Not stated");
        }

        List<String> items = new ArrayList<>();
        String section = benefits.group(1);
        Matcher bullets = Pattern.compile("(?i)(?:Paid time off|Medical|Retirement|Life and disability|Employee assistance|Other benefits)[^.]*\\.")
                .matcher(section);
        while (bullets.find()) {
            items.add(bullets.group().replaceAll("\\s+", " ").strip());
            if (items.size() == 12) break;
        }
        if (items.isEmpty()) {
            for (String item : section.split("(?<=[.!])\\s+")) {
                item = item.replaceAll("\\s+", " ").replaceAll("^[.\\-â€“â€” ]+", "").strip();
                if (item.length() >= 12 && item.length() <= 500) items.add(item);
                if (items.size() == 12) break;
            }
        }
        return items.isEmpty() ? List.of("Not stated") : items;
    }

    private static List<String> extractSectionItems(String text, String startLabels, String endLabels) {
        Matcher start = Pattern.compile("(?i)(?:" + startLabels + ")\\s*:")
                .matcher(text);
        if (!start.find()) {
            return List.of("Not stated");
        }

        String remainder = text.substring(start.end()).strip();
        Matcher end = Pattern.compile("(?i)(?:" + endLabels + ")\\s*:")
                .matcher(remainder);
        if (end.find()) {
            remainder = remainder.substring(0, end.start()).strip();
        }

        List<String> items = new ArrayList<>();
        for (String item : remainder.split("(?<=[.!])\\s+")) {
            item = item.replaceAll("\\s+", " ").replaceAll("^[.\\-â€“â€” ]+", "").strip();
            if (item.length() >= 12 && item.length() <= 500
                    && !item.toLowerCase().startsWith("l3harris")
                    && !item.toLowerCase().startsWith("please be aware")) {
                items.add(item);
            }
            if (items.size() == 12) {
                break;
            }
        }
        return items.isEmpty() ? List.of("Not stated") : items;
    }


    private record SearchResult(String title, String url, String description) {}
}
