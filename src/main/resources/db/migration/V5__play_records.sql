-- 판마다 플레이어 한 줄씩(혼자 하기·같이 하기, 회원·비회원 모두). 관리자 페이지에서 보고 CSV로 받는다.
-- 이름은 그 판에서 쓴 닉네임이고, 기기 열쇠를 보낸 화면이면 기기 해시와 꼬리표(이름#1234의 숫자)도 남긴다.
-- 같은 기기면 이름을 바꿔도 한 사람으로 묶고, 같은 이름이라도 기기가 다르면 나눈다.
CREATE TABLE play_record (
    id                BIGSERIAL PRIMARY KEY,
    finished_at       TIMESTAMPTZ      NOT NULL,
    room              VARCHAR(24)      NOT NULL,
    mode              VARCHAR(8)       NOT NULL,
    session_seconds   INTEGER          NOT NULL,
    player_count      INTEGER          NOT NULL,
    player            VARCHAR(32)      NOT NULL,
    rank              INTEGER          NOT NULL,
    starting_cash_won BIGINT           NOT NULL,
    net_worth_won     BIGINT           NOT NULL,
    return_percent    DOUBLE PRECISION NOT NULL,
    bankrupt          BOOLEAN          NOT NULL,
    work_income_won   BIGINT           NOT NULL,
    completed_tasks   INTEGER          NOT NULL,
    wrong_answers     INTEGER          NOT NULL,
    meetings          INTEGER          NOT NULL,
    trades            INTEGER          NOT NULL,
    loan_won          BIGINT           NOT NULL,
    device_hash       VARCHAR(64),
    tag               VARCHAR(4)
);
CREATE INDEX play_record_finished ON play_record (finished_at DESC);
CREATE INDEX play_record_player ON play_record (player, finished_at DESC);
CREATE INDEX play_record_device ON play_record (device_hash, finished_at DESC);
