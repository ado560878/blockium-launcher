use crate::State;
use crate::event::emit::emit_onboarding_checklist;
use crate::state::{
    OnboardingChecklist, OnboardingChecklistItem, get_onboarding_checklist,
    mark_onboarding_checklist_item,
};

#[tracing::instrument]
pub async fn get() -> crate::Result<OnboardingChecklist> {
    let state = State::get().await?;
    let checklist = get_onboarding_checklist(&state.pool).await?;

    // Accounts created before offline accounts counted as a Minecraft sign-in
    // would otherwise leave the checklist stuck on that step forever.
    if !checklist.has_logged_into_minecraft {
        let accounts =
            sqlx::query_scalar::<_, i64>("SELECT COUNT(*) FROM minecraft_users")
                .fetch_one(&state.pool)
                .await?;
        if accounts > 0 {
            mark_onboarding_checklist_item(
                OnboardingChecklistItem::LoggedIntoMinecraft,
                &state.pool,
            )
            .await?;
            return get_onboarding_checklist(&state.pool).await;
        }
    }

    Ok(checklist)
}

#[tracing::instrument]
pub async fn mark_created_instance() -> crate::Result<()> {
    mark(OnboardingChecklistItem::CreatedInstance).await
}

pub(crate) async fn mark_logged_into_minecraft() -> crate::Result<()> {
    mark(OnboardingChecklistItem::LoggedIntoMinecraft).await
}

pub(crate) async fn mark_logged_into_modrinth() -> crate::Result<()> {
    mark(OnboardingChecklistItem::LoggedIntoModrinth).await
}

async fn mark(item: OnboardingChecklistItem) -> crate::Result<()> {
    let state = State::get().await?;
    if let Some(checklist) =
        mark_onboarding_checklist_item(item, &state.pool).await?
    {
        emit_onboarding_checklist(checklist).await?;
    }

    Ok(())
}
