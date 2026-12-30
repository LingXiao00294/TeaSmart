-- V5: 统一知识库预置分类文案为中文习惯

UPDATE knowledge
SET category = '常见问题',
    updated_at = now()
WHERE category = 'FAQ';
