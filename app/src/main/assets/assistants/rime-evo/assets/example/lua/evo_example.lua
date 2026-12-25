local function init(env)
  local config = env.engine.schema.config
  local name = config:get_resource(env.name_space .. "/data")
  env.lookup = name and RewriteLookup(name) or nil
end

local function filter(input, env)
  local lookup = env.lookup
  for cand in input:iter() do
    local note = lookup and lookup:lookup(cand.text) or ""
    if note ~= "" then
      yield(ShadowCandidate(cand, cand.type, cand.text, note))
    else
      yield(cand)
    end
  end
end

local function fini(env)
  env.lookup = nil
end

return { init = init, func = filter, fini = fini }
