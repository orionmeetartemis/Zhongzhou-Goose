---@meta

---@class EvoContext: Context
---@field get_setting_value fun(self: EvoContext, id: string): string
---@field get_setting_values fun(self: EvoContext, id: string): string[]

---@class EvoConfig: Config
---@field get_resource fun(self: EvoConfig, path: string): string|nil

---@class EvoRewriteResource
---@field lookup fun(self: EvoRewriteResource, key: string): string
---@field lookup_all fun(self: EvoRewriteResource, key: string): string[]

---@class EvoAuxiliaryResource
---@field lookup fun(self: EvoAuxiliaryResource, text: string): string

---@param name string
---@return EvoRewriteResource|nil
function RewriteLookup(name) end

---@param group string
---@return EvoAuxiliaryResource|nil
function AuxiliaryLookup(group) end
