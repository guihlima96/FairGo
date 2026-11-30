-- Apenas após exportar o catálogo e as políticas. Preserva a extensão compartilhada.
DROP FUNCTION IF EXISTS politicas_aplicaveis(date);
DROP TABLE IF EXISTS politicas_territoriais;
DROP VIEW IF EXISTS parametros_municipais_legados;
DROP TABLE IF EXISTS municipios;
