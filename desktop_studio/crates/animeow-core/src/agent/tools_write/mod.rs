mod assistant_ops;
mod character_ops;
mod common;
mod mcp_ops;
mod rehydrate_ops;
mod taxonomy_ops;
pub(crate) mod tx;
mod work_ops;

#[cfg(test)]
mod tests;

pub use assistant_ops::{
    commit_assistant_proposal, create_command_mutations_proposal,
    create_memory_optimization_proposal, create_persona_mutations_proposal,
    is_local_only_proposal_kind, revert_assistant_proposal, summarize_assistant_configs_json,
};
pub use character_ops::create_character_mutations_proposal;
pub use common::proposal_has_non_revertible_or_destructive_ops;
pub use mcp_ops::{commit_mcp_call_proposal, create_mcp_call_proposal};
pub use rehydrate_ops::{
    build_rehydrate_op_from_detail, build_rehydrate_op_from_detail_full,
    build_rehydrate_op_from_detail_with_cover, create_migrate_covers_to_remote_proposal,
    create_rehydrate_metadata_proposal, enrich_create_args_from_bangumi,
    enrich_create_args_from_bangumi_with_policy,
    enrich_create_args_from_bangumi_with_policy_and_cache, enrich_create_args_with_report,
    enrich_create_op_from_detail, enrich_create_op_from_detail_with_options,
    filter_metadata_tags_for_rehydrate, normalize_studio_name, rehydrate_single_work_direct,
    BuiltRehydrateOp, EnrichCreateBatchReport, MigrateCoversOutcome, RehydrateProposalOutcome,
};
pub use taxonomy_ops::{
    create_merge_duplicates_proposal, create_series_mutations_proposal,
    create_tag_mutations_proposal,
};
pub use tx::{
    cancel_pending_proposal, commit_proposal, commit_proposal_as_auto, commit_proposals_batch,
    recover_proposal_writes, reject_proposal, revert_proposal, revert_proposals_batch,
};
pub use work_ops::{
    create_bulk_bind_proposal, create_work_mutations_proposal, should_auto_approve_work_proposal,
    BulkBindProposalOutcome,
};

pub(crate) use common::{
    raw_work_fields, restore_tag_links, restore_work_fields_from_snapshot, score_to_raw,
    validate_status, work_tag_links,
};
pub(crate) use tx::{apply_deferred_local_effects, DeferredLocalEffect};
