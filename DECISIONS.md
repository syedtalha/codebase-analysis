# Design Decisions & Rationale

This document captures the key architectural and implementation decisions made
during the development of this project. It focuses on **why** decisions were
made, not just **what** was built.

AI development assistants were used as coding aides under strict constraints
defined in `AGENT.md`. All final decisions were reviewed and curated manually.

---

## Decision 1: Schema-First Design

**Context**  
The project requires extracting knowledge from codebases using an LLM while
ensuring the output is deterministic, machine-readable, and verifiable.

**Decision**  
All output structures were defined upfront using JSON Schemas and corresponding
Java records, before implementing any ingestion, chunking, or LLM logic.

**Rationale**
- Enables OpenAI Structured Outputs
- Prevents schema drift
- Eliminates ad-hoc JSON parsing
- Allows early validation and testing

**Alternatives Considered**
- Free-form JSON parsing from text (rejected due to nondeterminism)

---

## Decision 2: Use of OpenAI Structured Outputs

**Context**  
LLMs often produce syntactically valid but structurally inconsistent JSON.

**Decision**  
All LLM interactions use OpenAI’s Structured Outputs feature, where the model
is constrained by an explicit JSON Schema.

**Rationale**
- Schema becomes a hard contract
- No regex or post-processing of text
- Typed deserialization directly into Java models
- Fail-fast behavior on schema violations

**Alternatives Considered**
- Prompt-only JSON enforcement (rejected as fragile)

---

## Decision 3: Local-First Codebase Analysis

**Context**  
The target codebase (e.g. SakilaProject) is hosted on GitHub.

**Decision**  
The analysis pipeline operates on a **local filesystem snapshot** of the codebase.
GitHub access is treated as an optional extension.

**Rationale**
- Deterministic and reproducible results
- Avoids network variability and API limits
- Keeps focus on analysis, not repository fetching
- Simplifies testing and reasoning

**Alternatives Considered**
- Direct GitHub API or clone access (deferred as non-core)

---

## Decision 4: Multi-Stage LLM Analysis Pipeline

**Context**  
Single-shot prompts that attempt to extract all information at once are
error-prone, token-heavy, and difficult to reason about.

**Decision**  
The analysis is split into multiple, narrowly scoped stages:
1. Project overview
2. Class purpose summary
3. Method and field extraction
4. Complexity and uncertainty analysis

**Rationale**
- Reduces cognitive load on the model
- Improves accuracy and consistency
- Allows token-efficient prompts
- Enables deterministic merging of results

**Alternatives Considered**
- Single monolithic analysis prompt (rejected)

---

## Decision 5: Deterministic Token-Aware Chunking

**Context**  
Large classes and files cannot fit into a single LLM request.

**Decision**  
A deterministic, heuristic token-aware chunking strategy was implemented:
- Prefer class-level structural boundaries
- Fallback to line-based splitting
- Final fallback to character splitting

**Rationale**
- Guarantees token safety
- Preserves semantic context where possible
- Avoids dependency on provider-specific tokenizers
- Fully deterministic

**Alternatives Considered**
- AST parsing (rejected as unnecessary complexity for this scope)

---

## Decision 6: Explicit Uncertainty Modeling

**Context**  
LLMs tend to hallucinate when information is unclear.

**Decision**  
An explicit `Uncertainty` object was added to all major schema entities.
Models are required to signal uncertainty rather than guess.

**Rationale**
- Makes ambiguity machine-readable
- Prevents silent hallucination
- Encourages conservative, evidence-based analysis

**Alternatives Considered**
- Optional fields or free-form notes (rejected as ambiguous)

---

## Decision 7: Prompt Constraints with Intentional Empty Sections

**Context**  
Different analysis stages require different subsets of information.

**Decision**  
Each prompt enforces strict constraints, explicitly requiring certain fields
to be empty depending on the stage (e.g., no methods during class summary).

**Rationale**
- Prevents over-extraction
- Reduces token usage
- Simplifies merging logic
- Improves determinism

---

## Decision 8: Prompt & Policy Separation

**Context**  
Safety and non-hallucination rules apply globally and change infrequently.

**Decision**  
Safety rules are stored separately (`policies/safety.md`) and automatically
prepended by the LLM adapter, not embedded in individual prompts.

**Rationale**
- Single source of truth for safety
- Easier auditing and review
- Prompts remain focused on task intent

---

## Decision 9: Thin, Focused LLM Adapter

**Context**  
LLM integration can easily leak into business logic.

**Decision**  
A dedicated `OpenAiStructuredAdapter` was implemented with a single responsibility:
Prompt + Schema → Typed Java Object.

**Rationale**
- Clear architectural boundary
- Easy to swap providers
- No orchestration or business logic leakage

---

## Decision 10: Linear, Explicit Orchestration

**Context**  
Complex pipelines can become hard to debug and reason about.

**Decision**  
The `AnalysisOrchestrator` executes stages sequentially and merges results
explicitly.

**Rationale**
- Readability over cleverness
- Deterministic execution
- Clear failure points
- Easy reviewer comprehension

---

## Decision 11: Minimal REST Entry Point

**Context**  
The system needs a simple way to trigger analysis.

**Decision**  
A minimal REST controller was added:

POST /api/analysis?path=/local/path

**Rationale**
- Clear API contract
- No business logic in controllers
- Easy to replace with CLI or batch job later

---

## Decision 12: Deferred Advanced Analysis Features

**Context**  
Several advanced analysis capabilities (dependency graphs, parallel execution, AST parsing) were considered during design.

**Decision**  
These features were intentionally deferred to prioritize a deterministic, verifiable baseline.

**Rationale**
- **Dependency-Aware Analysis (DAG):** Requires complex multi-pass resolution that introduces non-determinism and significant state management overhead.
- **Parallel Execution:** While faster, it complicates debugging and makes sequential reasoning harder to verify.
- **AST Parsing:** Adding a full Java parser increases dependency weight and maintenance burden for a project focused on LLM-based extraction.

**Trade-offs**
- We accept slower execution for higher verifiability.
- We accept less "deep" static analysis (e.g., call graphs) in exchange for a simpler, more robust architecture.

---

## Decision 13: Spring AI StructuredOutputConverter Integration

**Context**
The project initially used manual `ObjectMapper` deserialization for LLM responses, which duplicated logic available in Spring AI.

**Decision**
Integrated Spring AI's `BeanOutputConverter` into the `OpenAiStructuredAdapter` to handle response parsing.
- Refactored `PromptDefinition` to hold schemas as `Map<String, Object>` instead of raw strings.
- Added a fallback mechanism to manual `ObjectMapper` parsing to ensure robustness.

**Rationale**
- **Standardization:** Aligns with Spring AI best practices.
- **Type Safety:** Leverages Spring's built-in conversion facilities.
- **Maintainability:** Reduces custom deserialization code in the adapter.
- **Robustness:** Fallback ensures that if the converter fails (e.g., due to strict validation), the system can still attempt to recover.

---

## Final Guiding Principle

> **Correctness, determinism, and clarity were prioritized over convenience,
> creativity, or premature optimization.**

Every decision in this project was evaluated against that principle.

---