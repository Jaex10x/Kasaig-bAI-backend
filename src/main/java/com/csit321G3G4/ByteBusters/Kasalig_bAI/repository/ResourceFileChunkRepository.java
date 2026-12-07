package com.csit321G3G4.ByteBusters.Kasalig_bAI.repository;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import com.csit321G3G4.ByteBusters.Kasalig_bAI.entity.ResourceFileChunkEntity;

@Repository
public interface ResourceFileChunkRepository extends JpaRepository<ResourceFileChunkEntity, Long> {

    /** One stream of one file, in order. */
    List<ResourceFileChunkEntity> findByResourceIdAndPartOrderBySeqAsc(String resourceId, ResourceFileChunkEntity.Part part);

    /** One stream of several files, grouped by file and in order within each. */
    List<ResourceFileChunkEntity> findByResourceIdInAndPartOrderByResourceIdAscSeqAsc(Collection<String> resourceIds,
            ResourceFileChunkEntity.Part part);

    @Modifying
    @Query("delete from ResourceFileChunkEntity c where c.resourceId = :id")
    int deleteByResourceId(@Param("id") String resourceId);
}
