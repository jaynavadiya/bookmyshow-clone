-- KEYS: one per seat. ARGV[1]: owner, ARGV[2]: ttl in ms.
-- Returns the 1-based indexes of keys owned by someone else; nothing is written unless that list is empty.
local taken = {}
for i, key in ipairs(KEYS) do
    local holder = redis.call('GET', key)
    if holder and holder ~= ARGV[1] then
        table.insert(taken, i)
    end
end
if #taken > 0 then
    return taken
end
for _, key in ipairs(KEYS) do
    redis.call('SET', key, ARGV[1], 'PX', ARGV[2])
end
return taken
