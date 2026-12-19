@import com.github.vanroy.hooksfoundry.endpoints.ui.views.Views.Pager
@param Pager pager
<div class="table-foot">${pager.summary()}
    <div class="pager">
        @if(pager.previousUrl() != null)<a class="btn sm" href="${pager.previousUrl()}">‹ Previous</a>@else<span class="btn sm" aria-disabled="true">‹ Previous</span>@endif
        @if(pager.nextUrl() != null)<a class="btn sm" href="${pager.nextUrl()}">Next ›</a>@else<span class="btn sm" aria-disabled="true">Next ›</span>@endif
    </div>
</div>
