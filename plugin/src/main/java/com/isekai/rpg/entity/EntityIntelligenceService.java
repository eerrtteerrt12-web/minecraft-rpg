package com.isekai.rpg.entity;

/**
 * Contract for entity sentience classification and global sentient-death doom tracking.
 * Implemented by M3 module via ServiceLoader.
 */
public interface EntityIntelligenceService {

    boolean isSentient(String entityKey);

    long recordEntityDeath(String entityKey);

    DoomCounterSnapshot getCounterSnapshot();
}
