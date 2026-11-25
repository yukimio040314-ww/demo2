package com.example.mall.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.mall.entity.KnowledgeArticle;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 知识库检索：三档 SQL 各司其职。
 *
 * <p>ngram 分词对单字和长句都无效（已实测），所以调用方必须先给出关键词；
 * 这里只负责按布尔语义、OR 语义和 LIKE 各查一次，不在这里做任何文本处理。</p>
 */
@Mapper
public interface KnowledgeArticleMapper extends BaseMapper<KnowledgeArticle> {

    String COLUMNS = "id, title, category, content, keywords, status, priority, created_at, updated_at";

    /** 主查询：每个关键词前加 + 强制全部命中，避免 OR 把无关条目带出来。 */
    @Select("SELECT " + COLUMNS + ", MATCH(title, content, keywords) AGAINST(#{query} IN BOOLEAN MODE) AS score "
            + "FROM knowledge_article WHERE status = 1 "
            + "AND MATCH(title, content, keywords) AGAINST(#{query} IN BOOLEAN MODE) "
            + "ORDER BY score DESC LIMIT #{limit}")
    List<KnowledgeArticle> searchAllKeywords(@Param("query") String query, @Param("limit") int limit);

    /** 退一步：去掉 + 用 OR 语义，用于“关键词太多导致全不命中”的情况。 */
    @Select("SELECT " + COLUMNS + ", MATCH(title, content, keywords) AGAINST(#{query} IN BOOLEAN MODE) AS score "
            + "FROM knowledge_article WHERE status = 1 "
            + "AND MATCH(title, content, keywords) AGAINST(#{query} IN BOOLEAN MODE) "
            + "ORDER BY score DESC LIMIT #{limit}")
    List<KnowledgeArticle> searchAnyKeyword(@Param("query") String query, @Param("limit") int limit);

    /** 兜底：单字关键词进不了 ngram 索引，只能 LIKE；没有 score，按人工权重排序。 */
    @Select("<script>SELECT " + COLUMNS + ", 0 AS score FROM knowledge_article WHERE status = 1 AND ("
            + "<foreach collection='words' item='word' separator=' OR '>"
            + "title LIKE CONCAT('%', #{word}, '%') OR content LIKE CONCAT('%', #{word}, '%') "
            + "OR keywords LIKE CONCAT('%', #{word}, '%')"
            + "</foreach>) ORDER BY priority DESC, updated_at DESC LIMIT #{limit}</script>")
    List<KnowledgeArticle> searchLike(@Param("words") List<String> words, @Param("limit") int limit);
}
