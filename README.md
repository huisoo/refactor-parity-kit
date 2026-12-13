# Refactor Parity Kit (prototype)

[한국어](README.ko.md)

Review observable API changes after a refactor without having to run old and new code simultaneously. Use this as review evidence, not proof of program equivalence.

## Five-minute demo

Requirements: Java 17+, Maven 3.9+, Python 3 for the demo only.

    mvn package
    python3 examples/demo.py

The demo uses a synthetic local HTTP server and synthetic commit IDs. It shows a clean comparison, an array becoming null, an invalid response, a changed fixture manifest, and overwrite protection. See [sample report](examples/sample-report.md).

## On a real refactor

1. Run the baseline build locally against reset, synthetic data. Keep the output directory outside the coding agent's workspace.
2. Define a small JSON case file like [the example](examples/cases.json). Each entry is a GET path with an expected status. Object fields listed as JSON Pointers in 'ignore' are removed from both sides. Array order is significant.
3. Capture before asking the coding agent to edit. Save the exact running commit ID. The tool checks its format, not whether your process actually runs that revision.
4. Run the candidate with the same fixture and configuration, then compare:

    java -jar target/refactor-parity-kit-0.1.0.jar capture --base http://127.0.0.1:8080 --cases examples/cases.json --commit BASE_SHA --out /path/outside/agent/baseline.json
    java -jar target/refactor-parity-kit-0.1.0.jar compare --base http://127.0.0.1:8080 --cases examples/cases.json --commit CANDIDATE_SHA --baseline /path/outside/agent/baseline.json --out report.md

Replace the placeholders with full commit IDs and a real directory. Capture and comparison refuse to overwrite existing files. A change to the case-file bytes requires a fresh baseline. Exit 0 means captured or all selected cases match, 1 means differences, and 2 means inconclusive/invalid; inconclusive takes precedence over differences. An expected 404 is a valid test result.

## Data handling and scope

This prototype only calls loopback HTTP origins, without proxy, redirect following, credentials, or write methods. It stores baseline response values locally; use synthetic data only. Do not commit baseline files. On POSIX, new baseline files are owner-readable/writable only. This is not a security boundary against agents with permission to read or change those files.

Markdown omits response values and request URLs, but field names may still be sensitive. Review before sharing. Fixture labels are self-reported; reset actual data and settings before each run. This does not compare headers, performance, database state, or unlisted behaviors, and assumes a trusted local service with small responses. Baseline hashes identify the files used; they do not replace trusted storage or prove authenticity.
