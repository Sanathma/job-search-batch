# Dallas Lead Software Engineer Job Search

A Spring Boot application that searches daily for Lead Software Engineer jobs in Dallas, summarizes listings with Spring AI/Ollama, and persists summaries in H2 through Spring Data JPA.

## Run

```powershell
ollama serve
ollama pull llama3.2:1b
.\gradlew.bat bootRun
```

New job listings are summarized by Ollama when the search runs. Requirement extraction
recognizes common heading variations such as "Minimum Requirements", "What You'll Bring",
and "Candidate Requirements"; locally extracted details are used if summarization fails.

## APIs

```text
POST /api/v1/jobs/run
GET  /api/v1/jobs/runs/{executionId}
GET  /api/v1/jobs
GET  /api/v1/jobs?date=2026-12-02
GET  /h2-console
```

`POST /api/v1/jobs/run` returns an execution ID without waiting for the search.
Poll the run endpoint for its Spring Batch status and the listings committed so far.
`COMPLETED`, `FAILED`, `STOPPED`, `ABANDONED`, and `UNKNOWN` are terminal statuses;
failed runs can include partial results. The date endpoint returns the most recently
updated run with listings for that date (or legacy listings if no run ID is present).
Searches are queued and processed one at a time; each run keeps its own listings.

The scheduled batch runs at `08:00` according to `job-search.schedule`.

## H2

- JDBC URL: `jdbc:h2:file:./data/job-search-db;AUTO_SERVER=TRUE`
- User: `sa`
- Password: blank
