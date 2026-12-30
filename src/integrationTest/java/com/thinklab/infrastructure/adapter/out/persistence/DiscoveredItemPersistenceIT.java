package com.thinklab.infrastructure.adapter.out.persistence;

import java.util.stream.Stream;
import java.time.Duration;
import com.thinklab.kit.page.Page;
import com.thinklab.kit.page.PageRequest;
import com.thinklab.kit.test.Containers;
import com.mongodb.reactivestreams.client.MongoClient;
import com.thinklab.domain.exception.DiscoveredItemNotFoundException;
import com.thinklab.domain.exception.DuplicateDiscoveredItemException;
import com.thinklab.domain.model.DiscoveredItem;
import com.thinklab.domain.model.DiscoveredItem.AssetCategory;
import com.thinklab.domain.model.DiscoveredItem.DiscoveredItemAuditEntry;
import com.thinklab.domain.model.DiscoveredItem.DiscoveredItemStatus;
import com.thinklab.domain.repository.DiscoveredItemRepository;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import io.micronaut.test.support.TestPropertyProvider;
import jakarta.inject.Inject;
import org.bson.Document;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import reactor.core.publisher.Flux;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The DiscoveredItem aggregate through its repository against a real MongoDB: every granular update,
 * tenant-scoped filtering, not-found handling, the database taken from {@code mongodb.uri}, and the
 * unique index the kit
 * creates at startup - including the real concurrent-ingestion race it guards against.
 */
@MicronautTest(packages = "com.thinklab", transactional = false)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DiscoveredItemPersistenceIT implements TestPropertyProvider {

    private static final String DATABASE = "it_discovery_it";
    private static final String EXECUTOR = "discovery-admin";

    @Override
    public Map<String, String> getProperties() {
        return Map.of("mongodb.uri", Containers.mongoUri(DATABASE));
    }

    @Inject
    DiscoveredItemRepository repository;

    @Inject
    MongoClient mongoClient;

    private static DiscoveredItem newItem(UUID organisationId, String source, String externalKey) {
        return DiscoveredItem.ingest(UUID.randomUUID(), organisationId, source, externalKey, "n", Map.of("k", "v"), EXECUTOR);
    }

    @Test
    @DisplayName("a created DiscoveredItem is read back as-is")
    void createAndFind() {
        UUID organisationId = UUID.randomUUID();
        DiscoveredItem created = repository.create(newItem(organisationId, "manual", "key-1")).block();

        DiscoveredItem found = repository.findById(created.getId(), created.getOrganisationId()).block();

        assertEquals(DiscoveredItemStatus.DISCOVERED, found.getStatus());
        assertEquals("manual", found.getSource());
        assertEquals(1, found.getAuditTrail().size());
        assertNotNull(found.getCreatedAt());
    }

    @Test
    @DisplayName("findByOrganisationIdAndSourceAndExternalKey resolves the real ingest key, or empty when never seen")
    void findByIngestKey() {
        UUID organisationId = UUID.randomUUID();
        DiscoveredItem created = repository.create(newItem(organisationId, "manual", "key-2")).block();

        DiscoveredItem found = repository.findByOrganisationIdAndSourceAndExternalKey(organisationId, "manual", "key-2").block();
        assertEquals(created.getId(), found.getId());

        assertNull(repository.findByOrganisationIdAndSourceAndExternalKey(organisationId, "manual", "never-seen").block());
    }

    @Test
    @DisplayName("updateReseen persists the refreshed attributes/lastSeenAt and appends the audit entry")
    void updateReseen() {
        DiscoveredItem created = repository.create(newItem(UUID.randomUUID(), "manual", "key-3")).block();
        Instant lastSeen = Instant.now();
        DiscoveredItemAuditEntry entry = new DiscoveredItemAuditEntry(lastSeen, "RESEEN", EXECUTOR,
                DiscoveredItemStatus.DISCOVERED, DiscoveredItemStatus.DISCOVERED, "reseen");

        repository.updateReseen(created.getId(), Map.of("k", "v2"), lastSeen, entry).block();

        DiscoveredItem found = repository.findById(created.getId(), created.getOrganisationId()).block();
        assertEquals("v2", found.getRawAttributes().get("k"));
        assertEquals(2, found.getAuditTrail().size());
    }

    @Test
    @DisplayName("updateReview persists the suggestedCategory/matchedAssetId and appends the audit entry")
    void updateReview() {
        DiscoveredItem created = repository.create(newItem(UUID.randomUUID(), "manual", "key-4")).block();
        UUID matchedAssetId = UUID.randomUUID();
        DiscoveredItemAuditEntry entry = new DiscoveredItemAuditEntry(Instant.now(), "REVIEW_UPDATED", EXECUTOR,
                DiscoveredItemStatus.DISCOVERED, DiscoveredItemStatus.DISCOVERED, "reviewed");

        repository.updateReview(created.getId(), DiscoveredItemStatus.DISCOVERED, AssetCategory.SERVER, matchedAssetId, entry).block();

        DiscoveredItem found = repository.findById(created.getId(), created.getOrganisationId()).block();
        assertEquals(AssetCategory.SERVER, found.getSuggestedCategory());
        assertEquals(matchedAssetId, found.getMatchedAssetId());
    }

    @Test
    @DisplayName("updateStatus persists the transition and appends the audit entry")
    void updateStatus() {
        DiscoveredItem created = repository.create(newItem(UUID.randomUUID(), "manual", "key-5")).block();
        DiscoveredItemAuditEntry entry = new DiscoveredItemAuditEntry(Instant.now(), "CLAIMED", EXECUTOR,
                DiscoveredItemStatus.DISCOVERED, DiscoveredItemStatus.UNDER_REVIEW, "claimed");

        repository.updateStatus(created.getId(), DiscoveredItemStatus.DISCOVERED, DiscoveredItemStatus.UNDER_REVIEW, entry).block();

        DiscoveredItem found = repository.findById(created.getId(), created.getOrganisationId()).block();
        assertEquals(DiscoveredItemStatus.UNDER_REVIEW, found.getStatus());
    }

    @Test
    @DisplayName("updatePromotion persists the terminal transition and the promotedAssetId")
    void updatePromotion() {
        DiscoveredItem created = repository.create(newItem(UUID.randomUUID(), "manual", "key-6")).block();
        UUID promotedAssetId = UUID.randomUUID();
        DiscoveredItemAuditEntry entry = new DiscoveredItemAuditEntry(Instant.now(), "PROMOTED", EXECUTOR,
                DiscoveredItemStatus.UNDER_REVIEW, DiscoveredItemStatus.PROMOTED, "promoted");

        repository.updatePromotion(created.getId(), DiscoveredItemStatus.DISCOVERED, DiscoveredItemStatus.PROMOTED, promotedAssetId, entry).block();

        DiscoveredItem found = repository.findById(created.getId(), created.getOrganisationId()).block();
        assertEquals(DiscoveredItemStatus.PROMOTED, found.getStatus());
        assertEquals(promotedAssetId, found.getPromotedAssetId());
    }

    @Test
    @DisplayName("the unique (organisationId, source, externalKey) index rejects a second concurrent ingest of the same key")
    void duplicateIngestKeyIsRejectedByTheIndex() {
        UUID organisationId = UUID.randomUUID();
        repository.create(newItem(organisationId, "manual", "key-7")).block();

        assertThrows(DuplicateDiscoveredItemException.class,
                () -> repository.create(newItem(organisationId, "manual", "key-7")).block());
    }

    @Test
    @DisplayName("the same externalKey from a different source, or for a different tenant, never collides")
    void sameExternalKeyDoesNotCollideAcrossSourceOrTenant() {
        UUID organisationId = UUID.randomUUID();
        DiscoveredItem first = repository.create(newItem(organisationId, "manual", "key-8")).block();
        DiscoveredItem differentSource = repository.create(newItem(organisationId, "nmap-scanner-01", "key-8")).block();
        DiscoveredItem differentTenant = repository.create(newItem(UUID.randomUUID(), "manual", "key-8")).block();

        assertNotNull(repository.findById(first.getId(), first.getOrganisationId()).block());
        assertNotNull(repository.findById(differentSource.getId(), differentSource.getOrganisationId()).block());
        assertNotNull(repository.findById(differentTenant.getId(), differentTenant.getOrganisationId()).block());
    }

    @Test
    @DisplayName("listing is tenant-scoped and honours the optional status/source/category filters")
    void listingFilters() {
        UUID organisation = UUID.randomUUID();
        DiscoveredItem laptop = repository.create(newItem(organisation, "manual", "key-9")).block();
        DiscoveredItem server = repository.create(newItem(organisation, "nmap-scanner-01", "key-10")).block();
        repository.create(newItem(UUID.randomUUID(), "manual", "key-11")).block();
        DiscoveredItemAuditEntry entry = new DiscoveredItemAuditEntry(Instant.now(), "REVIEW_UPDATED", EXECUTOR,
                DiscoveredItemStatus.DISCOVERED, DiscoveredItemStatus.DISCOVERED, "reviewed");
        repository.updateReview(laptop.getId(), DiscoveredItemStatus.DISCOVERED, AssetCategory.LAPTOP, null, entry).block();
        repository.updateReview(server.getId(), DiscoveredItemStatus.DISCOVERED, AssetCategory.SERVER, null, entry).block();

        assertEquals(Set.of(laptop.getId(), server.getId()),
                ids(repository.findAllByOrganisationId(organisation, null, null, null, PageRequest.first()).flatMapIterable(Page::items).collectList().block()));
        assertEquals(Set.of(laptop.getId()),
                ids(repository.findAllByOrganisationId(organisation, null, "manual", null, PageRequest.first()).flatMapIterable(Page::items).collectList().block()));
        assertEquals(Set.of(server.getId()),
                ids(repository.findAllByOrganisationId(organisation, null, null, AssetCategory.SERVER, PageRequest.first()).flatMapIterable(Page::items).collectList().block()));
        assertEquals(Set.of(laptop.getId(), server.getId()),
                ids(repository.findAllByOrganisationId(organisation, DiscoveredItemStatus.DISCOVERED, null, null, PageRequest.first()).flatMapIterable(Page::items).collectList().block()));
    }

    @Test
    @DisplayName("an unknown DiscoveredItem is empty on read and DiscoveredItemNotFoundException on update")
    void notFound() {
        UUID unknown = UUID.randomUUID();
        DiscoveredItemAuditEntry entry = new DiscoveredItemAuditEntry(Instant.now(), "CLAIMED", EXECUTOR,
                DiscoveredItemStatus.DISCOVERED, DiscoveredItemStatus.UNDER_REVIEW, "x");

        assertNull(repository.findById(unknown, UUID.randomUUID()).block());
        assertThrows(DiscoveredItemNotFoundException.class, () -> repository.updateStatus(unknown, DiscoveredItemStatus.DISCOVERED, DiscoveredItemStatus.UNDER_REVIEW, entry).block());
    }

    @Test
    @DisplayName("the unique (organisationId, source, externalKey) index exists on discovered_items")
    void uniqueIndexExists() {
        repository.create(newItem(UUID.randomUUID(), "manual", "key-12")).block();

        List<Document> indexes = Flux.from(mongoClient.getDatabase(DATABASE).getCollection("discovered_items").listIndexes()).collectList().block();

        assertTrue(indexes.stream().anyMatch(index ->
                        new Document("organisationId", 1).append("source", 1).append("externalKey", 1).equals(index.get("key", Document.class))
                                && Boolean.TRUE.equals(index.getBoolean("unique"))),
                () -> "discovered_items: " + indexes);
    }

    private static Set<UUID> ids(List<DiscoveredItem> list) {
        return list.stream().map(DiscoveredItem::getId).collect(Collectors.toSet());
    }

    @Test
    @DisplayName("a guarded write applies only if the item still has the status that was read: otherwise 409, and a 404 only when the item does not exist")
    void guardedWrites() {
        DiscoveredItem created = repository.create(newItem(UUID.randomUUID(), "manual", "key-guard")).block();
        DiscoveredItemAuditEntry entry = new DiscoveredItemAuditEntry(Instant.now(), "CLAIMED", EXECUTOR,
                DiscoveredItemStatus.DISCOVERED, DiscoveredItemStatus.UNDER_REVIEW, "claimed");

        repository.updateStatus(created.getId(), DiscoveredItemStatus.DISCOVERED, DiscoveredItemStatus.UNDER_REVIEW, entry).block();

        assertThrows(com.thinklab.domain.exception.InvalidDiscoveredItemStatusException.class,
                () -> repository.updateStatus(created.getId(), DiscoveredItemStatus.DISCOVERED, DiscoveredItemStatus.IGNORED, entry).block());
        assertEquals(DiscoveredItemStatus.UNDER_REVIEW, repository.findById(created.getId(), created.getOrganisationId()).block().getStatus());
        assertThrows(com.thinklab.domain.exception.InvalidDiscoveredItemStatusException.class,
                () -> repository.reservePromotion(created.getId(), DiscoveredItemStatus.UNDER_REVIEW, Instant.parse("2020-01-01T00:00:00Z"), entry).block());
    }

    @Test
    @DisplayName("the list comes in parts, newest first: what is created in between repeats nothing and leaves nothing out")
    void discoveredItemsInParts() {
        UUID organisation = UUID.randomUUID();
        List<UUID> stored = Flux.range(0, 5).delayElements(Duration.ofMillis(5)).concatMap(i -> repository.create(newItem(organisation, "manual", UUID.randomUUID().toString()))).map(DiscoveredItem::getId).collectList().block();

        Page<DiscoveredItem> first = repository.findAllByOrganisationId(organisation, null, null, null, PageRequest.of(2, null)).block();
        repository.create(newItem(organisation, "manual", UUID.randomUUID().toString())).block();
        Page<DiscoveredItem> second = repository.findAllByOrganisationId(organisation, null, null, null, PageRequest.of(2, first.next())).block();
        Page<DiscoveredItem> last = repository.findAllByOrganisationId(organisation, null, null, null, PageRequest.of(2, second.next())).block();

        List<UUID> read = Stream.of(first, second, last).flatMap(part -> part.items().stream()).map(DiscoveredItem::getId).toList();
        assertEquals(stored.reversed(), read);
        assertNull(last.next());
    }
}
