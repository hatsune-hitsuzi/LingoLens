package com.hatsune.lingolens.module.wordasset.mapper;

import com.hatsune.lingolens.common.mybatis.PageList;
import com.hatsune.lingolens.common.mybatis.ParamContants;
import com.hatsune.lingolens.common.mybatis.provider.BaseDeleteProvider;
import com.hatsune.lingolens.common.mybatis.provider.BaseInsertProvider;
import com.hatsune.lingolens.common.mybatis.provider.BaseSelectProvider;
import com.hatsune.lingolens.common.mybatis.provider.BaseUpdateProvider;
import com.hatsune.lingolens.module.wordasset.domain.WordAssetDO;
import org.apache.ibatis.annotations.DeleteProvider;
import org.apache.ibatis.annotations.InsertProvider;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.SelectProvider;
import org.apache.ibatis.annotations.UpdateProvider;

import java.util.List;

/**
 * @author hatsune_hitsuzi
 * @since 2026-05-26
 */
@Mapper
public interface WordAssetMapper {

    @SelectProvider(type = BaseSelectProvider.class, method = "select")
    List<WordAssetDO> selectMany(WordAssetDO entity);

    @SelectProvider(type = BaseSelectProvider.class, method = "select")
    WordAssetDO selectOne(WordAssetDO entity);

    @SelectProvider(type = BaseSelectProvider.class, method = "selectByPrimaryKey")
    WordAssetDO selectByPrimaryKey(WordAssetDO entity);

    @SelectProvider(type = BaseSelectProvider.class, method = "selectPage")
    PageList<WordAssetDO> selectPage(@Param(ParamContants.ENTITIE) WordAssetDO entity,
                                     @Param(ParamContants.PAGE_NUMBER) int pageNumber,
                                     @Param(ParamContants.PAGE_SIZE) int pageSize);

    @DeleteProvider(type = BaseDeleteProvider.class, method = "deleteByPrimaryKey")
    int deleteByPrimaryKey(WordAssetDO entity);

    @InsertProvider(type = BaseInsertProvider.class, method = "insert")
    int insert(WordAssetDO entity);

    @InsertProvider(type = BaseInsertProvider.class, method = "batchInsert")
    int batchInsert(@Param(ParamContants.ENTITIES) List<WordAssetDO> entities);

    @UpdateProvider(type = BaseUpdateProvider.class, method = "updateByPrimaryKey")
    int updateByPrimaryKey(WordAssetDO entity);

    @Select("""
            SELECT *
            FROM word_assets
            WHERE word_key = #{wordKey}
            LIMIT 1
            """)
    WordAssetDO selectByWordKey(@Param("wordKey") String wordKey);

    @Select("""
            SELECT *
            FROM word_assets
            WHERE (
                COALESCE(enrichment_status, 'pending') <> 'enriched'
                OR language_payloads ILIKE '%I noticed the % in the scene%'
                OR language_payloads ILIKE '%I notice the % in the scene%'
                OR language_payloads ILIKE '%Captured spatial anchor%'
                OR language_payloads LIKE '%この画面で%を見つけた%'
                OR language_payloads LIKE '%この場面で%を見つけた%'
                OR language_payloads LIKE '%这个场景%注意到%'
                OR language_payloads LIKE '%�%'
                OR NOT EXISTS (
                    SELECT 1
                    FROM jsonb_array_elements(language_payloads::jsonb) AS payload(value)
                    WHERE payload.value ->> 'lang' = 'en'
                )
                OR NOT EXISTS (
                    SELECT 1
                    FROM jsonb_array_elements(language_payloads::jsonb) AS payload(value)
                    WHERE payload.value ->> 'lang' IN ('zh', 'zh-CN')
                )
                OR NOT EXISTS (
                    SELECT 1
                    FROM jsonb_array_elements(language_payloads::jsonb) AS payload(value)
                    WHERE payload.value ->> 'lang' = 'ja'
                )
                OR NOT EXISTS (
                    SELECT 1
                    FROM jsonb_array_elements(language_payloads::jsonb) AS payload(value)
                    WHERE payload.value ->> 'lang' = 'fr'
                )
                OR NOT EXISTS (
                    SELECT 1
                    FROM jsonb_array_elements(language_payloads::jsonb) AS payload(value)
                    WHERE payload.value ->> 'lang' = 'es'
                )
                OR NOT EXISTS (
                    SELECT 1
                    FROM jsonb_array_elements(language_payloads::jsonb) AS payload(value)
                    WHERE payload.value ->> 'lang' = 'ar'
                )
                OR EXISTS (
                    SELECT 1
                    FROM jsonb_array_elements(language_payloads::jsonb) AS payload(value)
                    WHERE payload.value ->> 'lang' IN ('zh', 'zh-CN', 'ja')
                      AND regexp_replace(lower(COALESCE(payload.value ->> 'word', '')), '[^a-z0-9]+', '', 'g')
                          = regexp_replace(lower(word_key), '[^a-z0-9]+', '', 'g')
                )
                OR EXISTS (
                    SELECT 1
                    FROM jsonb_array_elements(COALESCE(NULLIF(language_payloads, ''), '[]')::jsonb) AS payload(value)
                    WHERE payload.value ->> 'lang' IN ('en', 'zh', 'zh-CN', 'ja', 'fr', 'es', 'ar')
                      AND (
                          COALESCE(payload.value ->> 'word', '') = ''
                          OR COALESCE(payload.value ->> 'explanation', '') = ''
                          OR COALESCE(payload.value ->> 'example', '') = ''
                      )
                )
            )
              AND update_time < NOW() - (#{minAgeMinutes} * INTERVAL '1 minute')
            ORDER BY update_time ASC
            LIMIT #{limit}
            """)
    List<WordAssetDO> selectPendingEnrichment(@Param("limit") int limit,
                                              @Param("minAgeMinutes") int minAgeMinutes);

    @Select("""
            <script>
            WITH required(lang) AS (
                VALUES
                <foreach collection='languageCodes' item='languageCode' separator=','>
                    (#{languageCode})
                </foreach>
            )
            SELECT *
            FROM word_assets asset
            WHERE EXISTS (
                SELECT 1
                FROM required
                WHERE NOT EXISTS (
                    SELECT 1
                    FROM jsonb_array_elements(COALESCE(NULLIF(asset.language_payloads, ''), '[]')::jsonb) AS payload(value)
                    WHERE payload.value ->> 'lang' = required.lang
                      AND COALESCE(payload.value ->> 'word', '') != ''
                      AND COALESCE(payload.value ->> 'explanation', '') != ''
                      AND COALESCE(payload.value ->> 'example', '') != ''
                )
            )
            ORDER BY asset.id
            LIMIT #{limit}
            </script>
            """)
    List<WordAssetDO> selectMissingLanguagePayloads(@Param("languageCodes") List<String> languageCodes,
                                                    @Param("limit") int limit);
}
