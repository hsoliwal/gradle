<!-- SPDX-License-Identifier: Apache-2.0 -->
# Maven #320 semantic operator catalogue through native Gradle

Maven #320 owns the strictly sorted four/five-column semantic operator
catalogue, normalized-logic and structural matching, digest/source binding
and all typed residues. A matched operator remains REVIEW_ONLY, not semantic
proof, behavior equivalence, or authority to execute a recipe.

Gradle's existing opt-in `m3CodeAgent` only gains an optional
`operatorCatalog` RegularFileProperty. It reuses the existing bounded
project-local, symlink-refusing `localInput` validation at 65,536 bytes.
The CLI wrapper permits `--operator-catalog` **only** with a separate
`--machine-evidence` input and only for Maven CodeAgentMain. The normal
Maven pre/post build hook, compiler and native Gradle scheduler are unchanged.

Original source pinned to merged Maven #320:
207f57ca92b7a97a8525dd84b11dbb82e9c2a218
Original Maven smart-builder declares Java21. The cross-fork workflow builds
and executes that Maven engine on Java21, but runs native Gradle TestKit under
a separate JDK17/JDK21 matrix. A real Maven/JAR CodeAgent test supplies one
source-bound machine atom and one matching FOLD operator, then refuses
unsorted catalogue mutations. A separate case rejects any catalogue without
a validated machine ledger before Maven is launched.

Original Maven CodeAgent must retain `semanticProofAuthenticated=false`,
`promotionAuthority=false`, and `recipeExecuted=false`. No trained model,
no automatic OpenRewrite apply, no source mutations, no cache skips.

Qualification: original Maven `mvn verify`, two non-skipped Gradle TestKit
methods, existing/new deterministic argv unit tests, and canonical
OpenRewrite SDK replay/fixed points are REQUIRED, NOT RUN here.
Keep draft until authentic JDK17/21 CI and human DCO review complete.
