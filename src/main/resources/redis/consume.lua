local key = KEYS[1]
local limit = tonumber(ARGV[1])
local window = tonumber(ARGV[2])
local ttl = redis.call('PTTL', key)
if ttl == -2 then
    redis.call('SET', key, '1', 'PX', window)
    return {1, limit - 1, window}
end

-- Give corrupt persistent state a finite lifetime, but never grant on that basis.
if ttl == -1 then
    redis.call('SET', key, 'invalid', 'PX', window)
    return {-1, 0, window}
end
local value = redis.pcall('GET', key)
if type(value) ~= 'string' or #value > 7 or not value:match('^[1-9]%d*$')
        or tonumber(value) > 1000000 or ttl > 86400000 then
    return {-1, 0, ttl}
end
local count = tonumber(value)
if count >= limit then
    return {0, 0, ttl}
end
redis.call('INCR', key)
return {1, limit - count - 1, ttl}
