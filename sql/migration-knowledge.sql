-- 知识库：单表存储，ngram 全文索引（MySQL 8）
-- 可重复执行：表存在则跳过
CREATE TABLE IF NOT EXISTS knowledge_article (
    id         BIGINT       PRIMARY KEY AUTO_INCREMENT,
    title      VARCHAR(120) NOT NULL,
    category   VARCHAR(32)  NOT NULL,
    content    TEXT         NOT NULL,
    keywords   VARCHAR(255) NOT NULL DEFAULT '',
    status     TINYINT      NOT NULL DEFAULT 1,
    priority   INT          NOT NULL DEFAULT 0,
    created_at DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_article_title (title),
    FULLTEXT KEY ft_article (title, content, keywords) WITH PARSER ngram
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
