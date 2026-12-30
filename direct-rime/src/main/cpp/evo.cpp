/* SPDX-License-Identifier: LGPL-2.1-or-later */
#include "engine.h"
#include <stdexcept>
#include "rime-extensions.h"
#include <algorithm>
#include <string_view>
#include <utility>

namespace direct_rime {
namespace {
template<class F> struct Cleanup {
    F run;
    ~Cleanup() { run(); }
};
template<class F> Cleanup(F) -> Cleanup<F>;

std::string text(const char* value) { return value ? value : ""; }
}

bool Engine::candidateEditAvailable() {
    owner();
    return gate(generation_) == Ready && !sessionNoLearning_ && evoExtensions(api_);
}

int Engine::candidateEditMask(int64_t generation, int64_t revision, int index, bool global) {
    owner();
    if (index < 0 || gate(generation) != Ready || revision != revision_) return 0;
    if (!candidateEditAvailable()) return 0;
    const auto evo = evoApi(api_);
    const bool filtered = !strokeSequence_.empty();
    const auto target = filtered ? strokeTarget(index, !global) : std::optional<size_t>(index);
    if (!target) return 0;
    // The same page/global mapping as action 14/15. Bits match DirectRimeCandidateSequence IDs.
    const auto allowed = [&](const char* action) {
        return evo.edit_candidate(session_, *target, !filtered && !global, action);
    };
    int mask = 0;
    if (allowed("can_auto_delete")) mask |= 1 << 5;
    if (allowed("can_manual_up")) mask |= 1 << 2;
    if (allowed("can_manual_down")) mask |= 1 << 3;
    if (allowed("can_manual_delete")) mask |= 1 << 4;
    if (mask) candidateQueriesObserved_ = true;

    // Both EVO 1ca9aa0a and 66a96983c report 1.18.0. The former ends at slot 31
    // and rejects all can_* names. The latter introduced queries with a 32-slot
    // table, but no capability flag. A positive query also covers shorter backports.
    constexpr auto legacyEnd = rimeApiExtensionBase() + 31 * sizeof(void*);
    if (candidateQueriesObserved_ || rimeApiDataEnd(api_) > legacyEnd) return mask;

    // A legacy engine can only validate the operation on execution. Check that
    // the target exists before offering its four actions. strokeTarget did this
    // for a filtered list above.
    if (!filtered && global && candidates(generation, index, 1).empty()) return 0;
    if (!filtered && !global) {
        RimeContext context{};
        RIME_STRUCT_INIT(RimeContext, context);
        if (!api_->get_context(session_, &context)) return 0;
        Cleanup freeContext{[&] { api_->free_context(&context); }};
        if (index >= context.menu.num_candidates) return 0;
    }
    return (1 << 2) | (1 << 3) | (1 << 4) | (1 << 5);
}

bool Engine::schemaSwitchSelectionAvailable() {
    owner();
    return started_ && evoExtensions(api_) && evoApi(api_).select_switch;
}

bool Engine::nativeSettingsAvailable() {
    owner();
    if (!started_ || api_->is_maintenance_mode() || deployFailed_.load() || !evoExtensions(api_))
        return false;
    const auto evo = evoApi(api_);
    return evo.get_settings && evo.free_string_list && evo.get_setting && evo.free_setting_values &&
        evo.get_setting_info && evo.select_setting;
}

std::vector<std::vector<std::string>> Engine::runtimeSettings(const std::string& schema) {
    owner();
    std::vector<std::vector<std::string>> rows;
    if (!started_ || api_->is_maintenance_mode() || deployFailed_.load())
        throw std::runtime_error("输入引擎正在准备或不可用");
    if (!nativeSettingsAvailable()) return rows;
    if (!hasDeployedSchema(schema)) throw std::runtime_error("输入方案配置已改变");
    const auto evo = evoApi(api_);
    // EVO's ConfigComponent caches weak references. Hold a schema Config for the
    // entire enumeration so get_settings/get_setting_info/get_setting reuse its
    // ConfigData instead of repeatedly parsing the compiled YAML. The public API
    // still resolves every descriptor and value; do not duplicate its semantics.
    const bool canClose = RIME_API_AVAILABLE(api_, config_close);
    RimeConfig schemaConfig{};
    const bool schemaPinned = canClose && RIME_API_AVAILABLE(api_, schema_open) &&
        api_->schema_open(schema.c_str(), &schemaConfig);
    Cleanup closeSchema{[&] { if (schemaPinned) api_->config_close(&schemaConfig); }};

    RimeStringList groups{};
    if (!evo.get_settings(schema.c_str(), &groups)) throw std::runtime_error("无法读取输入方案设置");
    Cleanup freeGroups{[&] { evo.free_string_list(&groups); }};
    if (groups.size && !groups.list) throw std::runtime_error("输入方案设置列表无效");
    const auto session = gate(generation_) == Ready && !sessionNoLearning_ ? session_ : 0;
    RimeConfig userConfig{};
    const bool userPinned = canClose && RIME_API_AVAILABLE(api_, user_config_open) &&
        api_->user_config_open("user", &userConfig);
    Cleanup closeUser{[&] { if (userPinned) api_->config_close(&userConfig); }};
    rows.reserve(groups.size);
    for (size_t i = 0; i < groups.size; ++i) {
        const auto group = text(groups.list[i]);
        char label[4096]{};
        Bool fixed = False;
        if (!evo.get_setting_info(schema.c_str(), group.c_str(), label, sizeof(label), &fixed))
            throw std::runtime_error("无法读取输入方案设置说明");
        RimeSettingMode mode{};
        RimeSettingValue* values = nullptr;
        size_t count = 0;
        if (!evo.get_setting(session, schema.c_str(), group.c_str(), &mode, &values, &count))
            throw std::runtime_error("无法读取输入方案设置值");
        Cleanup freeValues{[&] { evo.free_setting_values(values, count); }};
        if (!values || !count || mode < kRimeSettingBoolean || mode > kRimeSettingMultiple)
            throw std::runtime_error("输入方案设置值无效");
        std::vector<std::string> row{group, label, std::to_string(mode), fixed ? "1" : "0"};
        for (size_t j = 0; j < count; ++j) {
            const auto& item = values[j];
            row.insert(row.end(), {text(item.value), text(item.label), item.selected ? "1" : "0"});
        }
        rows.push_back(std::move(row));
    }
    return rows;
}

bool Engine::selectRuntimeSetting(const std::string& schema, const std::string& group,
                                  const std::vector<std::string>& values) {
    owner();
    if (!nativeSettingsAvailable()) return false;
    std::vector<const char*> selected;
    for (const auto& value : values) selected.push_back(value.c_str());
    const auto session = gate(generation_) == Ready && !sessionNoLearning_ ? session_ : 0;
    if (!evoApi(api_).select_setting(session, schema.c_str(), group.c_str(), selected.data(),
                                     selected.size()))
        return false;
    invalidateStatusCache();
    clearCodeChoices();
    ++optionsRevision_;
    return true;
}

void Engine::prepareCodeChoices() {
    const auto evo = evoApi(api_);
    if (session_ && evoExtensions(api_) && evo.prepare_code_choice_layers)
        evo.prepare_code_choice_layers(session_);
}

bool Engine::setCodeChoiceReadable(bool readable) {
    owner();
    if (codeChoiceReadable_ == readable) return false;
    codeChoiceReadable_ = readable;
    ++tabsRevision_;
    return true;
}

void Engine::clearCodeChoices() {
    picker_ = {};
    selectedCodePrefix_.clear();
}

bool Engine::readCodeChoices(const Snapshot& snapshot, std::vector<Tab>& tabs, ChoiceRefresh refresh) {
    const auto evo = evoApi(api_);
    if (hasCodeChoiceGraph(api_)) {
        if (snapshot.preedit.empty() || !snapshot.commit.empty()) clearCodeChoices();
        if (!snapshot.preedit.empty()) tabs = positionedTabs(refresh);
        return true;
    }
    if (!evoExtensions(api_)) return false;
    if (snapshot.preedit.empty() || !evo.select_code_choice) {
        clearCodeChoices();
        return true;
    }

    const auto raw = text(api_->get_input(session_));
    if (!snapshot.commit.empty() || raw.compare(0, selectedCodePrefix_.size(), selectedCodePrefix_) != 0)
        clearCodeChoices();
    const auto append = [&](const RimeCodeChoice& choice, const char* display) {
        if (choice.start >= choice.end || choice.end > raw.size()) return;
        const auto boundary = [&](size_t pos) {
            return pos == raw.size() || (static_cast<unsigned char>(raw[pos]) & 0xc0) != 0x80;
        };
        if (!boundary(choice.start) || !boundary(choice.end)) return;
        auto replacement = text(choice.replacement);
        auto label = text(choice.label);
        auto alias = text(display);
        std::u16string decoded;
        if (alias == label || !utf16(alias, decoded)) alias.clear();
        if (label.empty() || replacement.empty() || !utf16(label, decoded) ||
            !utf16(replacement, decoded)) return;
        tabs.push_back({std::move(label), 0, choice.start, choice.end, std::move(replacement), std::move(alias)});
    };
    size_t count = 0;
    if (evo.get_code_choice_details && evo.free_code_choice_details) {
        RimeCodeChoiceDetail* choices = nullptr;
        if (evo.get_code_choice_details(session_, &choices, &count)) {
            Cleanup free{[&] { evo.free_code_choice_details(choices, count); }};
            for (size_t i = 0; choices && i < count; ++i)
                append(choices[i].choice, choices[i].display_code);
        }
    } else {
        RimeCodeChoice* choices = nullptr;
        if (evo.get_code_choices(session_, &choices, &count)) {
            Cleanup free{[&] { evo.free_code_choices(choices, count); }};
            for (size_t i = 0; choices && i < count; ++i) append(choices[i], nullptr);
        }
    }
    // Prefer the next unresolved code after the previous pick.
    if (!selectedCodePrefix_.empty()) {
        std::stable_partition(tabs.begin(), tabs.end(),
            [&](const Tab& choice) { return choice.end > selectedCodePrefix_.size(); });
    }
    return true;
}

bool Engine::selectCodeChoice(int index) {
    if (index < 0 || static_cast<size_t>(index) >= tabs_.size()) return false;
    const auto& tab = tabs_[index];
    if (hasCodeChoiceGraph(api_)) return applyCodeChoice(tab);
    const auto evo = evoApi(api_);
    if (evoExtensions(api_) && evo.select_code_choice) {
        if (!evo.select_code_choice(session_, tab.start, tab.end, tab.replacement.c_str()))
            return false;
        const auto raw = text(api_->get_input(session_));
        clearCodeChoices();
        if (tab.start <= raw.size() && raw.compare(tab.start, tab.replacement.size(), tab.replacement) == 0)
            selectedCodePrefix_ = raw.substr(0, tab.start + tab.replacement.size());
        return true;
    }
    const auto select = legacyTabs(api_).select;
    return select && select(session_, 0, tab.label.c_str(), tab.span);
}
}
