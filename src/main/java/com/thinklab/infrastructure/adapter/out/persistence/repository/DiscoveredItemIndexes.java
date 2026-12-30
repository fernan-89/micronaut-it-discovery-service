package com.thinklab.infrastructure.adapter.out.persistence.repository;

import com.mongodb.client.model.IndexModel;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.thinklab.kit.data.DeclaredIndexes;
import jakarta.inject.Singleton;

import java.util.List;

/**
 * The indexes of the collection, which the kit creates at startup (kit ADR-012). The unique one is what keeps two ingestions of the same
 * item, at the same time, from storing it twice.
 */
@Singleton
public class DiscoveredItemIndexes implements DeclaredIndexes {

    static final String INGEST_KEY = "organisationId_1_source_1_externalKey_1";

    @Override
    public String collection() {
        return DiscoveredItemMongoRepositoryAdapter.COLLECTION_NAME;
    }

    @Override
    public List<IndexModel> indexes() {
        return List.of(
                new IndexModel(Indexes.ascending("organisationId", "source", "externalKey"), new IndexOptions().name(INGEST_KEY).unique(true)),
                DiscoveredItemMongoRepositoryAdapter.NEWEST_FIRST.index("organisationId"));
    }
}
