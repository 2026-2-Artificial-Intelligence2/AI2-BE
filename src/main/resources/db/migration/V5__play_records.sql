-- 판마다 플레이어 한 줄씩(혼자 하기·같이 하기, 회원·비회원 모두). 관리자 페이지에서 보고 CSV로 받는다.
-- 이름은 그 판에서 쓴 닉네임이라 같은 사람인지 확실히 구분하지는 못한다.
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
    loan_won          BIGINT           NOT NULL
);
CREATE INDEX play_record_finished ON play_record (finished_at DESC);
CREATE INDEX play_record_player ON play_record (player, finished_at DESC);
