# Codebase Analysis using LLMs (Spring Boot + Spring AI)

## Overview

This project implements a **deterministic, multi-stage codebase analysis pipeline**
that uses a Large Language Model (LLM) to extract **structured knowledge** from a Java
codebase.

The system analyzes a local snapshot of a repository (e.g. SakilaProject),
extracts architectural and structural insights, and produces **machine-readable JSON**
that conforms to predefined schemas.

This is **not a chatbot** and **not an IDE plugin**.  
It is a backend analysis engine designed for correctness, reproducibility, and clarity.

---

## Objectives

- Analyze a Java codebase programmatically
- Extract structured knowledge such as:
    - High-level project overview
    - Class purposes
    - Fields and method signatures
    - Complexity and ambiguity observations
- Enforce strict, schema-driven JSON output
- Avoid hallucination and non-deterministic behavior
- Demonstrate best practices for LLM integration

---

## Key Design Principles

### 1. Schema-First Design
All outputs are defined by **explicit JSON Schemas** and corresponding Java records.
The LLM is constrained to these schemas using **OpenAI Structured Outputs**.

This ensures:
- Deterministic structure
- Type safety
- No manual JSON parsing
- Early validation of correctness

---

### 2. Multi-Stage Analysis Pipeline

The analysis is intentionally split into multiple passes:

1. **Project Overview**
    - High-level summary based on structure and metadata
2. **Class Summary**
    - Purpose of each class
3. **Method & Field Extraction**
    - Detailed structural extraction
4. **Complexity & Uncertainty Analysis**
    - Identification of complexity, ambiguity, or unclear logic

Each stage has:
- A dedicated prompt
- A clear responsibility
- A constrained output schema

This avoids overloading a single LLM call and improves accuracy.

---

### 3. Determinism Over Creativity

- Low / zero temperature for all prompts
- Token-aware chunking
- Explicit uncertainty modeling
- No speculative inference

If something is unclear, the system records **uncertainty explicitly**
instead of guessing.

---

### 4. Local-First Analysis

The system analyzes a **local filesystem snapshot** of a codebase.

Reasons:
- Reproducibility
- Deterministic results
- Reduced complexity
- GitHub access treated as an optional extension

---

## Architecture Overview

```mermaid
graph TD
    Controller --> AnalysisOrchestrator
    AnalysisOrchestrator --> CodebaseReader
    AnalysisOrchestrator --> TokenChunker
    AnalysisOrchestrator --> PromptLoader
    AnalysisOrchestrator --> OpenAiStructuredAdapter
    OpenAiStructuredAdapter --> Models[Schema-validated Java Models]
```

### Key Components

- **CodebaseReader**
    - Recursively scans local directories
    - Reads Java source files
- **TokenChunker**
    - Splits code into token-safe, structurally aware chunks
- **PromptLoader**
    - Loads versioned prompt definitions from YAML
- **OpenAiStructuredAdapter**
    - Executes schema-driven LLM calls using Spring AI
- **AnalysisOrchestrator**
    - Coordinates all stages and merges results deterministically

---

## Technology Stack

- Java 17
- Spring Boot
- Spring AI
- OpenAI (Structured Outputs)
- Jackson (JSON / YAML)
- Maven

---

## Running the Application

### Prerequisites
- Java 17+
- Maven
- OpenAI API key

### Set the API key:
```bash
export OPENAI_API_KEY=your_key_here
```

### Start the application
```bash
mvn spring-boot:run
```

## Triggering an Analysis

### REST Endpoint
`POST /api/analysis?path=/absolute/path/to/codebase`

### Example (curl)
```bash
curl -X POST "http://localhost:8080/api/analysis?path=/path/to/SakilaProject"
```

## Response

The response is a JSON document conforming to the `CodebaseAnalysis` schema, containing:
- Project summary
- Class reports
- Field and method metadata
- Explicit uncertainty indicators

---

## Output Characteristics

- Strict valid JSON
- Schema-compliant
- Machine-consumable
- Deterministic for the same input

---

## Limitations & Assumptions

- Static analysis only (no runtime behavior)
- Java source files only (`.java`)
- Token counting uses a heuristic approximation
- GitHub access is not implemented (local-first by design)
- LLM accuracy depends on code clarity and chunking

---

## Future Enhancements / TODOs

The following features were considered but intentionally deferred to prioritize a deterministic baseline:

- **Dependency-Aware Analysis:** Building a full dependency graph (DAG) to analyze class relationships and hierarchy.
- **Parallel Execution:** Using Spring Batch to parallelize independent analysis units for performance.
- **Richer Static Analysis:** Integrating a formal Java parser (e.g., JavaParser or ASM) for deeper structural understanding before LLM processing.

These items represent the next logical steps for scaling the system.

---

## AI Usage Transparency

AI development assistants were used as coding aides under strict constraints.
All architectural decisions, schemas, and final code were reviewed and curated manually.

Design rules for AI usage are documented in `AGENT.md`.
Key architectural decisions are documented in `docs/DECISIONS.md`.

---

## Conclusion

This project demonstrates how LLMs can be integrated into backend systems
responsibly and deterministically, using schemas, staged analysis, and
clear architectural boundaries.

It prioritizes correctness and reproducibility over novelty or convenience.
