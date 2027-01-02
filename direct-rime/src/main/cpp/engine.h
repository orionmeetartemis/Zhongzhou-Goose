#pragma once
#include <rime_api.h>
#include "stroke-filter.h"
#include <atomic>
#include <array>
#include <cstdint>
#include <optional>
#include <map>
#include <mutex>
#include <set>
#include <string>
#include <thread>
#include <vector>

namespace direct_rime {
// No Android/Fcitx dependencies: exercise the safety contract against a fake RimeApi.
enum Gate { Ready = 0, Maintenance = 1, NoSession = 2, Stale = 3, DeployFailed = 4 };
struct Snapshot {
    int64_t generation = 0, revision = 0, optionsRevision = 0, tabsRevision = 0;
    // -1: absent; otherwise (pre-operation UTF-16 code units << 1) | starts-with-slash.
    int64_t inputStatistics = -1;
    bool handled = true, ascii = false, lastPage = true;
    Gate gate = NoSession;
    int cursor = 0, page = 0, highlighted = -1;
    int selStart = 0, selEnd = 0; // UTF-8 offsets into preedit.
    std::string commit, preedit, schema, schemaName, preview;
    std::vector<std::string> candidates, comments, tabs, labels;
    std::string strokeSequence;
    bool strokeAvailable = false, strokeTruncated = false;
    int64_t strokeEpoch = 0;
    // Level/text pairs and type/text/comment triples. Holes retain the original panel indices.
    int64_t panelRevision = 0;
    std::vector<std::string> panelTips, auxiliaryCandidates;
    bool canReusePresentation(const Snapshot& previous) const;
    bool canCachePresentation() const;
};
struct Tab {
    std::string label;
    size_t span = 0, start = 0, end = 0;
    std::string replacement;
    std::string alias{};
    bool operator==(const Tab& other) const {
        return label == other.label && span == other.span && start == other.start &&
            end == other.end && replacement == other.replacement &&
            alias == other.alias;
    }
};
struct RawInput { std::string text; int caret; };

struct EngineLog {
#ifdef DIRECT_RIME_HAS_LOG_HANDLER
    decltype(&RimeSetLogHandler) setHandler = nullptr;
    void (*write)(RimeLogLevel, const char*) = nullptr;
#endif
};
bool hasCodeChoiceGraph(RimeApi* api);

class Engine {
public:
    explicit Engine(RimeApi* api, EngineLog log = {});
    // minLogLevel is librime's min_log_level (0=INFO, 2=ERROR). The logger is process-wide,
    // so only the first start after a process launch can change it.
    void start(const std::string& shared, const std::string& user,
               const std::string& version = "development", bool fullCheck = false,
               int minLogLevel = 2);
    void stop();
    Snapshot begin(int64_t generation, const std::string& program, bool noLearning = false,
                   bool reuseAcrossApps = false, bool resetAscii = false);
    Snapshot end(int64_t generation);
    Snapshot key(int64_t generation, int sym, int mask, bool release, bool statistics = false);
    // Candidate/tab indices belong to a particular snapshot, never a later composition.
    Snapshot action(int64_t generation, int64_t revision, int action, int index,
                    const std::string& value, bool statistics = false);
    std::optional<RawInput> rawInput(int64_t generation, int64_t revision);
    bool deploy();
    // True when the last forced deployment reported failures but left a usable workspace.
    bool deploymentDegraded() const;
    std::vector<std::string> schemas();
    std::vector<std::string> schemaEntries();
    std::vector<std::string> options();
    std::vector<std::string> prewarmAssets(Bool (*cancelled)(void*) = nullptr, void* userdata = nullptr);
    bool candidateEditAvailable();
    int candidateEditMask(int64_t generation, int64_t revision, int index, bool global);
    bool setCodeChoiceReadable(bool readable);
    bool nativeSettingsAvailable();
    bool schemaSwitchSelectionAvailable();
    std::vector<std::vector<std::string>> runtimeSettings(const std::string& schema);
    bool selectRuntimeSetting(const std::string& schema, const std::string& group,
                              const std::vector<std::string>& values);
    // Wanxiang super_sequence returns four slots/defaults: up, down, reset, pin.
    // EVO returns ["evo-editor-bindings-v1", rawKey, rawAction, ...] in iterator order,
    // including noop/unknown actions and unreadable actions as empty strings. No bindings
    // returns empty. The frontend resolves keys/collisions and selects candidate actions.
    std::vector<std::string> sequenceKeys(bool evo);
    std::string schemaSelection();
    // Schema activated for a new session; falls back to the first enabled schema when no
    // input session exists yet (for example, while the settings page is open).
    std::string currentSchema();
    // Selected option followed by enabled options in the deployed schema. Identity is supplied
    // by the authorized engine slot; arbitrary option round-trips are not capability detection.
    std::vector<std::string> inputTypeState(const std::string& schema, bool evo);
    bool selectInputType(const std::string& schema, const std::string& option, bool evo,
                         int64_t expectedGeneration = -1);
    bool selectSchemas(const std::vector<std::string>& ids);
    bool sync();
    std::string syncDir() const;
    std::string syncId() const;
    bool changeSyncId(const std::string& expected, const std::string& replacement);
    enum class UserDictionaryOperation { Backup, Restore, Export, Import };
    int userDictionaryOperation(UserDictionaryOperation operation, const std::string& dictionary,
                                const std::string& snapshot);
    std::vector<std::string> candidates(int64_t generation, int offset, int limit);
    std::vector<int64_t> sessionStats() const;
    // ns: core/session, read_commit/context/status, input_tabs, core thread CPU.
    // Then core deltas: minor/major faults, voluntary/involuntary context switches.
    // Additional owner-thread IO ns: open/read/write/sync/stat, then call count.
    std::array<int64_t, 16> operationTiming() const;
private:
    struct StatusCache {
        int64_t generation;
        RimeSessionId session;
        int64_t optionsRevision;
        std::string schema, schemaName;
        bool ascii;
    };
    void owner() const;
    bool resetForUserData();
    Gate gate(int64_t generation) const;
    enum class ChoiceRefresh { Context, Display, Replacement };
    Snapshot snapshot(int64_t generation, bool handled = true, int64_t inputStatistics = -1,
                      ChoiceRefresh refresh = ChoiceRefresh::Context);
    bool highlightLanded(size_t index, bool pageLocal);
    void clearStroke(bool advanceEpoch = true);
    void rebuildStrokeView();
    void presentStroke(Snapshot& snapshot, int pageSize, const std::string& selectKeys);
    std::optional<size_t> strokeTarget(int index, bool pageLocal);
    bool strokeRootMatches() const;
    bool verifyStrokeTarget(const StrokeCandidate& target);
    bool selectStroke(int index, bool pageLocal);
    void moveStrokePage(bool backward);
    // True means the key belongs to the filtered view and must never reach Rime's raw menu.
    bool strokeKey(int sym, int mask);
    void invalidateStatusCache();
    void readStatus(Snapshot& snapshot);
    int64_t captureInputStatistics(bool requested) const;
    void configurePanel() noexcept;
    void resetPanel() noexcept;
    void readPanel(Snapshot& result) noexcept;
    void clearSession();
    void bindSession(bool noLearning, bool reuse, bool resetAscii = false);
    void configureLog(bool enable);
    void prepareCodeChoices();
    void clearCodeChoices();
    bool readCodeChoices(const Snapshot& snapshot, std::vector<Tab>& tabs, ChoiceRefresh refresh);
    bool applyCodeChoice(const Tab& choice);
    std::vector<Tab> positionedTabs(ChoiceRefresh refresh);
    struct PickedCode {
        size_t start, end;
        bool usesFollowingByte;
    };
    struct {
        std::string input;
        size_t caret = 0;
        int64_t optionsRevision = -1;
        std::vector<PickedCode> selected;
        std::vector<Tab> tabs;
    } picker_;
    bool selectCodeChoice(int index);
    void initialize(bool fullCheck);
    void acceptUsableDeployment();
    bool deploymentUsable();
    bool hasDeployedSchema(const std::string& schema);
    bool fixSchemaListOrder();
    // librime writes var/option/<name> only when its own switcher menu toggles
    // an option listed in switcher/save_options. This frontend sets options
    // directly, so mirror that rule; otherwise every new native session (another
    // app's editor) reverts the user's switch to the schema default.
    void applyInputTypePreference();
    void setOption(const std::string& option, bool value);
    void loadSaveOptions();
    bool saveableOption(const std::string& option);
    // A long-lived reused session keeps librime's shared user ConfigData alive, so closing
    // the public handle does not serialize it. Flush through the public tree after writes.
    bool flushUserConfig(RimeConfig& config);
    void logSaveOptionFlushFailure(const char* stage);
    // Notifications only enqueue option names. After the outer key/action, memory is
    // compared with this cache so context-only resets are not persisted while Switcher's
    // own save_options writes are still flushed.
    void primeUserOptionCache();
    void flushNotifiedSaveOptions();
    void clearSaveOptionTracking();
    void rememberOption(const std::string& option, bool value);
    static void notification(void* context, RimeSessionId, const char* type, const char* value);
    RimeApi* api_;
    // The Engine is bound to one loaded library, even across restarts and profile changes.
    bool candidateQueriesObserved_ = false;
    EngineLog log_;
    const std::thread::id owner_;
    bool started_ = false, setup_ = false, active_ = false;
    // Current input-type learning policy; it may change within one editor generation.
    std::atomic<bool> sessionNoLearning_{false}; // Also read on librime log callback threads.
    enum class SyncResult { Idle, Waiting, Succeeded, Failed };
    std::atomic<SyncResult> syncResult_{SyncResult::Idle};
    enum class MaintenanceResult { Idle, Requested, Running, Succeeded, Failed };
    std::atomic<MaintenanceResult> maintenanceResult_{MaintenanceResult::Idle};
    std::atomic<bool> deployFailed_{false};
    // A forced deployment can fail one schema task while still producing the workspace and
    // the remaining schemas; frontends such as Foxy keep using that engine. Track the
    // warning state without blocking input.
    std::atomic<bool> deployDegraded_{false};
    std::atomic<int64_t> optionsRevision_{0};
    RimeSessionId session_ = 0;
    std::atomic<bool> panelSchemaChanged_{false};
    bool panelEnabled_ = false;
    uint64_t panelRevision_ = 0;
    std::vector<bool> auxiliarySelectable_;
    int64_t generation_ = 0, revision_ = 0, tabsRevision_ = 0;
    int64_t sessionsCreated_ = 0, sessionsReused_ = 0, sessionsEnded_ = 0;
    std::string sessionProgram_;
    std::string shared_, user_, version_;
    int minLogLevel_ = 2;
    std::vector<Tab> tabs_;
    std::string selectedCodePrefix_;
    bool codeChoiceReadable_ = true;
    static constexpr size_t strokeScanLimit = 2000;
    StrokeDictionary strokeDictionary_;
    std::string strokeSequence_, strokeSelectKeys_;
    std::vector<StrokeCandidate> strokeView_;
    bool strokeAvailable_ = false, strokeViewDirty_ = true, strokeTruncated_ = false;
    int strokePage_ = 0, strokePageSize_ = 5, strokeHighlight_ = 0;
    int64_t strokeEpoch_ = 0;
    // Unfiltered presentation is the root identity; stroke operations do not replace it.
    std::optional<Snapshot> strokeRoot_;
    std::string strokeRootInput_;
    size_t strokeRootCaret_ = 0;
    // A key intercepted on press must not invoke a schema binding on its release either.
    std::set<int> strokeSuppressedReleases_;
    std::optional<StatusCache> statusCache_;
    // Value-only list of the deployed workspace, invalidated before native finalize
    // and initialize. Never retain a RimeConfig or a core-owned pointer here.
    std::optional<std::vector<std::string>> deployedSchemaEntries_;
    bool saveOptionsLoaded_ = false;
    std::set<std::string> saveOptions_;
    std::mutex optionNotificationMutex_;
    std::set<std::string> pendingOptionNotifications_;
    bool userOptionCacheLoaded_ = false;
    std::map<std::string, std::optional<bool>> userOptionCache_;
    bool saveOptionFlushFailureLogged_ = false;
    // Preferences only: never retain composition, commits or a prior editor snapshot.
    std::map<std::string, std::string> inputTypePreferences_;
    std::array<int64_t, 16> timing_{};
};

// Strict UTF-8 decoding for JNI strings and the patched API's occasionally invalid labels.
bool utf16(const std::string& input, std::u16string& output);
}
