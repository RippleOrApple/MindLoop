-- 保存实际覆盖的候选题文本，题库调整排序后仍能识别。
ALTER TABLE practice_session ADD COLUMN covered_probes LONGTEXT;
