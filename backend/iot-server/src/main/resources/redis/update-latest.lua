-- 每组参数依次为点位 ID、Unix 毫秒时间戳、质量、工程值、失败类别、失败原因。
-- 点位 ID、时间和十进制读数以字符串存储，避免 Lua JSON 编码改变有效位。
local changed = 0
for i = 1, #ARGV, 6 do
    local field, at, quality, value = ARGV[i], ARGV[i + 1], ARGV[i + 2], ARGV[i + 3]
    local previous = redis.call('HGET', KEYS[1], field)
    local state = previous and cjson.decode(previous) or {}
    local updated = false

    -- 两个时间分别比较。同一毫秒先到者优先，失败记录不能清除有效值。
    if not state.lastAttemptAtMs or tonumber(at) > tonumber(state.lastAttemptAtMs) then
        state.lastAttemptAtMs = at
        state.lastQuality = quality
        state.failureType = quality == 'BAD' and ARGV[i + 4] or nil
        state.failureReason = quality == 'BAD' and ARGV[i + 5] or nil
        updated = true
    end
    -- 迟到的读数可能晚于上次成功，却早于最近一次失败。
    if quality == 'GOOD' and (not state.lastGoodAtMs or tonumber(at) > tonumber(state.lastGoodAtMs)) then
        state.lastGoodAtMs = at
        if value == 'true' or value == 'false' then
            state.booleanValue = value == 'true'
            state.numericValue = nil
        else
            state.numericValue = value
            state.booleanValue = nil
        end
        updated = true
    end
    if updated then
        redis.call('HSET', KEYS[1], field, cjson.encode(state))
        changed = changed + 1
    end
end
return changed
