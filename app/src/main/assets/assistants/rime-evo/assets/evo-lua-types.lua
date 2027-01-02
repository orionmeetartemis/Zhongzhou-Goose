---@meta

---@class EvoPanelTip
---@field id string
---@field text string
---@field level string
---@field priority integer

---@class EvoContext: Context
---@field panel_enabled boolean
---@field panel_generation integer
---@field panel_revision integer
---@field set_tip fun(self: EvoContext, id: string, text: string, level?: string, priority?: integer, generation?: integer): boolean
---@field clear_tip fun(self: EvoContext, id: string, generation?: integer): boolean
---@field get_tips fun(self: EvoContext): EvoPanelTip[]
---@field set_aux_candidates fun(self: EvoContext, source: string, items: Candidate[], fallback: boolean, generation: integer): boolean
---@field get_aux_candidates fun(self: EvoContext): Candidate[]
---@field select_aux_candidate fun(self: EvoContext, index: integer, revision: integer): boolean # Zero-based index from the displayed revision.
---@field setting_selected fun(self: EvoContext, id: string, value: string): boolean
---@field get_setting_value fun(self: EvoContext, id: string): string
---@field get_setting_values fun(self: EvoContext, id: string): string[]

---@class EvoEngine: Engine
---@field context EvoContext
---@field select_setting fun(self: EvoEngine, id: string, values: string[]): boolean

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
