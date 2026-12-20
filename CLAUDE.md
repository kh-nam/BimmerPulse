# BimmerPulse

## Testing workflow

For behavior changes with branches or state transitions, write the tests first with a separate agent, then implement. Trivial edits (one- or two-line tweaks such as wording changes) are done inline without an agent.

1. Write the requirements as plain sentences and show them to the user before handing them over.
2. Start a new agent and give it only the requirements and the public contract (interface signatures and where the test helpers such as `FakeTransport` / `source()` live), not the implementation.
3. Tell the agent to assert with contains-style checks rather than exact full-message matches, so tests do not over-specify wording.
4. Run the new tests and confirm they fail for the intended reason, not because of a compile error.
5. Implement. If a test still fails, check the requirement first; do not edit the test just to make it pass.

Why: when one context writes both the code and its tests, the tests drift to match the implementation.
