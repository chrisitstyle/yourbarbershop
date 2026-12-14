import { useRef } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useTranslation } from "react-i18next";
import { toast } from "sonner";

export default function useCreateBooking({ createOrder, queryKeys, onSuccess }) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const lastRequest = useRef(null);

  const { mutate, isPending } = useMutation({
    mutationFn: ({ data, idempotencyKey }) => createOrder(data, idempotencyKey),
    onSuccess: (response) => {
      lastRequest.current = null;

      // Refresh in the background so checkout never waits for a refetch.
      for (const queryKey of queryKeys) {
        queryClient.invalidateQueries({ queryKey }).catch(() => {
          console.error("Failed to refresh booking data");
        });
      }

      if (response?.checkoutUrl) {
        window.location.href = response.checkoutUrl;
        return;
      }

      toast.success(t("orders.successMessage"));
      onSuccess?.(response);
    },
    onError: (error) => {
      const message = error?.response?.data || error?.message;
      toast.error(
        typeof message === "string" && message ? message : t("orders.errorMessage"),
      );
    },
  });

  function createBooking(data) {
    // Keep the key across failures, including a lost response after creation.
    const signature = JSON.stringify(data);
    if (lastRequest.current?.signature !== signature) {
      lastRequest.current = { signature, idempotencyKey: globalThis.crypto.randomUUID() };
    }
    mutate({ data, idempotencyKey: lastRequest.current.idempotencyKey });
  }

  return { createBooking, isPending };
}
