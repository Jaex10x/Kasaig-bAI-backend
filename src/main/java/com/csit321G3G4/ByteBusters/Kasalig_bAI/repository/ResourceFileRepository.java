package com.csit321G3G4.ByteBusters.Kasalig_bAI.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import com.csit321G3G4.ByteBusters.Kasalig_bAI.entity.ResourceFileEntity;

@Repository
public interface ResourceFileRepository extends JpaRepository<ResourceFileEntity, Long> {

    /** The text of some uploaded files, without loading the files themselves (for the AI). */
    interface TextView {
        String getResourceId();

        String getText();

        int getPageCount();
    }

    /** What the resource record says about its file, without loading the file. */
    interface InfoView {
        String getFileName();

        String getContentType();

        long getSizeBytes();

        int getPageCount();

        boolean isReadable();
    }

    Optional<ResourceFileEntity> findByResourceId(String resourceId);

    @Query("select f.fileName as fileName, f.contentType as contentType, f.sizeBytes as sizeBytes, f.pageCount as pageCount, "
            + "f.readable as readable from ResourceFileEntity f where f.resourceId = :id")
    Optional<InfoView> findInfoByResourceId(@Param("id") String resourceId);

    @Query("select f.resourceId as resourceId, f.text as text, f.pageCount as pageCount "
            + "from ResourceFileEntity f where f.resourceId in :ids")
    List<TextView> findTextsByResourceIdIn(@Param("ids") Collection<String> ids);

    @Modifying
    @Query("delete from ResourceFileEntity f where f.resourceId = :id")
    int deleteByResourceId(@Param("id") String resourceId);
}
