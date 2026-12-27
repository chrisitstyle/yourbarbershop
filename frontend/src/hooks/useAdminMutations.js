import { useMutation, useQueryClient } from "@tanstack/react-query";
import userService from "../api/userService.js";
import offerService from "../api/offerService.js";
import orderService from "../api/orderService.js";
import guestOrderService from "../api/guestOrderService.js";
import { invalidateAppointmentCalendar } from "./appointmentCalendarQueries";

// Keep invalidation non-blocking so callers can update the view immediately
function useAdminListMutation(mutationFn, queryKey, errorMessage, onSuccess, affectsCalendar = false) {
  const queryClient = useQueryClient();

  const { mutateAsync } = useMutation({
    mutationFn,
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey });
      if (affectsCalendar) void invalidateAppointmentCalendar(queryClient);
      onSuccess?.();
    },
    onError: (error) => console.error(errorMessage, error),
  });

  return mutateAsync;
}

export function useOfferMutations(onAdded) {
  const addOffer = useAdminListMutation(
    (offer) => offerService.addOffer(offer),
    ["offers"],
    "Failed to add offer:",
    onAdded,
  );
  const deleteOffer = useAdminListMutation(
    (id) => offerService.deleteOffer(id),
    ["offers"],
    "Failed to delete offer:",
  );

  return { addOffer, deleteOffer };
}

export function useUserMutations(onAdded) {
  const addUser = useAdminListMutation(
    (user) => userService.addUser(user),
    ["users"],
    "Failed to add user:",
    onAdded,
  );
  const deleteUser = useAdminListMutation(
    (id) => userService.deleteUser(id),
    ["users"],
    "Failed to delete user:",
    undefined,
    true,
  );

  return { addUser, deleteUser };
}

export function useOrderMutations() {
  const deleteOrder = useAdminListMutation(
    (id) => orderService.deleteOrder(id),
    ["orders"],
    "Failed to delete order:",
    undefined,
    true,
  );
  const deleteGuestOrder = useAdminListMutation(
    (id) => guestOrderService.deleteGuestOrder(id),
    ["guestOrders"],
    "Failed to delete guest order:",
    undefined,
    true,
  );

  return { deleteOrder, deleteGuestOrder };
}
