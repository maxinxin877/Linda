package com.minicoze.server.knowledge.support;

import org.springframework.context.annotation.Import;

/**
 * Adds the deterministic ModelCatalogClient stub on top of {@link RagInfraTestBase}.
 * Stage tests that exercise the real HTTP model client extend RagInfraTestBase directly.
 */
@Import(StubModelCatalogConfig.class)
public abstract class RagIntegrationTestBase extends RagInfraTestBase {
}