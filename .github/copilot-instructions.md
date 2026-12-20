# Copilot Instructions for beregningsplattformen

<!-- This file captures repository-specific context.
     Nav-wide language and framework conventions are provided by installed Copilot instructions. -->

## Repository Overview

<!-- TODO: Describe what this application does, who uses it, and key architecture decisions -->

## Tech Stack

- Kotlin

## Key Patterns

<!-- TODO: Document project-specific patterns, e.g.:
     - Authentication flow
     - Data access patterns
     - API conventions -->

## Internal Libraries

- Follow [bruk-av-biblioteker](skills/bruk-av-biblioteker/SKILL.md) when selecting or using an internal library.
- When a change under `libs/` can affect functionality, update `bruk-av-biblioteker` and any other skills that describe the affected functionality in the same change. This applies even if the public API signature stays the same. Formatting-only and documentation-only changes are exempt.

## Minimal Editing

When fixing a bug or implementing a feature, change only what is necessary.
Do not rename variables, restructure working code, or refactor beyond the task at hand.
Keep diffs small and focused so they are easy to review.

## Code Review

- Flag missing skill updates when a change under `libs/` can affect functionality. Check that the same pull request documents what consumers need to know, even if the API signature stays the same.
- Check that SQL queries use parameters (`?` or named parameters), not string concatenation. Flag secrets, tokens, or credentials in code.
- Check for Kotest matchers such as `shouldBe` in Kotlin tests. Prefer sealed classes when modeling state.
- Check that user-facing text uses Norwegian Bokmål and avoids unnecessary anglicisms.
- Check that GitHub Actions are pinned to a full commit SHA with a version comment.
- Flag unrelated renames, restructuring without justification, and refactoring outside the pull request scope.
