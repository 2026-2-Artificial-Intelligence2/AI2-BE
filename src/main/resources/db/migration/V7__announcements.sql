CREATE TABLE announcement (
    id BIGSERIAL PRIMARY KEY,
    category TEXT NOT NULL CHECK (category IN ('업데이트', '점검')),
    title TEXT NOT NULL,
    body TEXT NOT NULL,
    published_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

INSERT INTO announcement (category, title, body, published_at, updated_at)
VALUES ('업데이트', '거래 규칙 변경',
        E'비상 대출을 종료했습니다.\n신용 매수는 2배와 3배를 선택할 수 있습니다.\n급락 구간의 시세 변동을 조정했습니다.',
        TIMESTAMPTZ '2026-12-01 02:53:34+09', TIMESTAMPTZ '2026-12-01 02:53:34+09');
