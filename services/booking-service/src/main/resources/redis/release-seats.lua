-- KEYS: one per seat. ARGV[1]: owner. Returns the number of claims deleted.
-- Compare-and-delete: after our claim expires someone else may own the key, and theirs must survive.
local released = 0
for _, key in ipairs(KEYS) do
    if redis.call('GET', key) == ARGV[1] then
        released = released + redis.call('DEL', key)
    end
end
return released
