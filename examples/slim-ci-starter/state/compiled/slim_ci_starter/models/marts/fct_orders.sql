select
    o.order_id,
    o.customer_id,
    o.gross_amount_eur,
    o.ordered_at
from analytics.stg_orders as o
